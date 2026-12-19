package com.winlator.xconnector;
import android.util.Log;

import android.util.SparseArray;
import androidx.annotation.Keep;
import java.io.IOException;
import java.nio.ByteBuffer;

public class XConnectorEpoll implements Runnable {
    private static final String TAG = "XConnectorEpoll";

    private final String connectorLabel;
    private final ConnectionHandler connectionHandler;
    private final int epollFd;
    private Thread epollThread;
    private final RequestHandler requestHandler;
    private final int serverFd;
    private final int shutdownFd;
    private volatile boolean running = false;
    private boolean multithreadedClients = false;
    // Linux nice value for the connector's threads (android.os.Process.THREAD_PRIORITY_*); null keeps the default.
    private Integer threadPriority = null;
    private boolean canReceiveAncillaryMessages = false;
    private boolean monitorClients = true;
    private int initialInputBufferCapacity = 128;
    private int initialOutputBufferCapacity = 128;
    private final SparseArray<Client> connectedClients = new SparseArray<>();

    private boolean addFdToEpoll(int epollFd, int fd) {
        return XConnectorEpollNative.addFdToEpoll(epollFd, fd);
    }

    public static native void closeFd(int i);

    private static void closeTrackedFd(int fd) {
        XConnectorEpollNative.closeFd(fd);
    }

    private int createAFUnixSocket(String path) {
        return XConnectorEpollNative.createAFUnixSocket(path);
    }

    private int createEpollFd() {
        return XConnectorEpollNative.createEpollFd();
    }

    private int createEventFd() {
        return XConnectorEpollNative.createEventFd();
    }

    private boolean doEpollIndefinitely(int epollFd, int serverFd, boolean addClientToEpoll) {
        return XConnectorEpollNative.doEpollIndefinitely(this, epollFd, serverFd, addClientToEpoll);
    }

    private void removeFdFromEpoll(int epollFd, int fd) {
        XConnectorEpollNative.removeFdFromEpoll(epollFd, fd);
    }

    private boolean waitForSocketRead(int clientFd, int shutdownFd) {
        return XConnectorEpollNative.waitForSocketRead(this, clientFd, shutdownFd);
    }

    static {
        System.loadLibrary("winlator");
    }

    public XConnectorEpoll(UnixSocketConfig socketConfig, ConnectionHandler connectionHandler, RequestHandler requestHandler) {
        this.connectionHandler = connectionHandler;
        this.requestHandler = requestHandler;
        this.connectorLabel = socketConfig.path + " [" + connectionHandler.getClass().getSimpleName() + "/" + requestHandler.getClass().getSimpleName() + "]";
        int createAFUnixSocket = createAFUnixSocket(socketConfig.path);
        this.serverFd = createAFUnixSocket;
        if (createAFUnixSocket < 0) {
            throw new RuntimeException("Failed to create an AF_UNIX socket.");
        }
        int createEpollFd = createEpollFd();
        this.epollFd = createEpollFd;
        if (createEpollFd < 0) {
            closeTrackedFd(createAFUnixSocket);
            throw new RuntimeException("Failed to create epoll fd.");
        }
        if (!addFdToEpoll(createEpollFd, createAFUnixSocket)) {
            closeTrackedFd(createAFUnixSocket);
            closeTrackedFd(createEpollFd);
            throw new RuntimeException("Failed to add server fd to epoll.");
        }
        int createEventFd = createEventFd();
        this.shutdownFd = createEventFd;
        if (!addFdToEpoll(createEpollFd, createEventFd)) {
            closeTrackedFd(createAFUnixSocket);
            closeTrackedFd(createEventFd);
            closeTrackedFd(createEpollFd);
            throw new RuntimeException("Failed to add shutdown fd to epoll.");
        }
        this.epollThread = new Thread(this, "XConnectorEpoll:" + this.connectorLabel);
    }

    private String logPrefix() {
        return "[" + this.connectorLabel + "]";
    }

    public synchronized void start() {
        Thread thread;
        if (!this.running && (thread = this.epollThread) != null) {
            this.running = true;
            Log.d(TAG, logPrefix() + " Starting connector thread (epollFd=" + this.epollFd + ", serverFd=" + this.serverFd + ", shutdownFd=" + this.shutdownFd + ")");
            thread.start();
        }
    }

    public synchronized void stop() {
        if (this.running && this.epollThread != null) {
            Log.d(TAG, logPrefix() + " Stopping connector thread (connectedClients=" + getConnectedClientsCount() + ")");
            this.running = false;
            requestShutdown();
            while (this.epollThread.isAlive()) {
                try {
                    this.epollThread.join();
                } catch (InterruptedException e) {
                }
            }
            this.epollThread = null;
        }
    }

    @Override // java.lang.Runnable
    public void run() {
        applyThreadPriority();
        while (this.running) {
            if (!doEpollIndefinitely(this.epollFd, this.serverFd, !this.multithreadedClients && this.monitorClients)) {
                if (this.running) {
                    Log.e(TAG, logPrefix() + " epoll loop exited unexpectedly; shutting down all X clients (epollFd=" + this.epollFd + ", serverFd=" + this.serverFd + ", shutdownFd=" + this.shutdownFd + ", connectedClients=" + getConnectedClientsCount() + ", multithreadedClients=" + this.multithreadedClients + ", monitorClients=" + this.monitorClients + ")");
                }
                break;
            }
        }
        shutdown();
    }

    @Keep
    private void handleNewConnection(int fd) {
        final Client client = new Client(this, new ClientSocket(fd));
        client.connected = true;
        if (this.multithreadedClients) {
            client.shutdownFd = createEventFd();
            client.pollThread = new Thread(() -> {
                applyThreadPriority();
                connectionHandler.handleNewConnection(client);
                while (client.connected &&                        // stay in loop
                        waitForSocketRead(client.clientSocket.fd,  // until socket readable
                                client.shutdownFd)) { }  //   or shutdown signalled
                // The peer hung up (or poll failed): tear the client down here, otherwise its fds,
                // its map entry and its ALSA stream stayed alive until the whole connector stopped.
                if (client.connected) killConnection(client);
            });
            // Registered before the thread starts so its first read (and a quick hang-up) finds it.
            synchronized (this.connectedClients) {
                this.connectedClients.put(fd, client);
            }
            client.pollThread.start();
        } else {
            this.connectionHandler.handleNewConnection(client);
            synchronized (this.connectedClients) {
                this.connectedClients.put(fd, client);
            }
        }
    }

    @Keep
    private void handleExistingConnection(int fd) {
        Client client = getClient(fd);
        if (client == null) {
            return;
        }
        XInputStream inputStream = client.getInputStream();
        try {
            if (inputStream != null) {
                if (inputStream.readMoreData(this.canReceiveAncillaryMessages) > 0) {
                    int activePosition = 0;
                    while (this.running && this.requestHandler.handleRequest(client)) {
                        activePosition = inputStream.getActivePosition();
                    }
                    inputStream.setActivePosition(activePosition);
                    return;
                }
                killConnection(client);
                return;
            }
            this.requestHandler.handleRequest(client);
        } catch (IOException e) {
            killConnection(client);
        } catch (RuntimeException e) {
            // A malformed request from one guest client used to escape this thread and crash the
            // whole app (and with it the game). Drop just that client instead.
            android.util.Log.e("XConnectorEpoll", "Request handler failed, dropping the client", e);
            killConnection(client);
        }
    }

    public Client getClient(int fd) {
        synchronized (this.connectedClients) {
            return this.connectedClients.get(fd);
        }
    }

    // Frame-pacing back-pressure: the fd leaves epoll until delayNs elapses, so
    // the client stalls in its own blocking call while the epoll thread stays
    // free. Single-threaded mode only.
    // Process-wide daemon scheduler, never shut down: connector teardown must
    // not be involved — stop() is synchronized and joins the epoll thread, so
    // any scheduler cleanup on the shutdown path can deadlock against it.
    private static final class PauseScheduler {
        static final java.util.concurrent.ScheduledExecutorService INSTANCE =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "XConnectorPause");
                    t.setDaemon(true);
                    return t;
                });
    }

    public void pauseClientReads(Client client, long delayNs) {
        if (this.multithreadedClients || !client.connected || !this.running || client.pacingExempt) return;
        long deadlineNs = System.nanoTime() + delayNs;
        final java.util.concurrent.ScheduledExecutorService sched = PauseScheduler.INSTANCE;
        synchronized (client) {
            // One pending re-arm per client, keyed to the latest deadline; an
            // earlier task firing first would resume reads before the newest
            // frame's slot.
            if (client.pauseTask != null && !client.pauseTask.isDone()) {
                // Repeated supersedes within one pause window mean the client
                // pipelines frames without a per-frame sync; read-suspension
                // cannot pace such a client smoothly (its loop only feels the
                // brake in whole batches), so it runs uncapped instead.
                if (client.pacedSupersedes++ >= 8) {
                    client.pacingExempt = true;
                    Log.i(TAG, logPrefix() + " client fd " + client.clientSocket.fd
                            + " pipelines frames without a per-frame sync; SHM pacing exempted");
                    return;
                }
                if (client.pauseDeadlineNs >= deadlineNs) return;
                client.pauseTask.cancel(false);
            }
            removeFdFromEpoll(this.epollFd, client.clientSocket.fd);
            client.pauseDeadlineNs = deadlineNs;
            client.pauseTask = sched.schedule(() -> {
                synchronized (client) {
                    client.pauseTask = null;
                    client.pacedSupersedes = 0;
                    if (client.connected && this.running) {
                        addFdToEpoll(this.epollFd, client.clientSocket.fd);
                    }
                }
            }, delayNs, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    private void cancelPendingPause(Client client) {
        synchronized (client) {
            if (client.pauseTask != null) {
                client.pauseTask.cancel(false);
                client.pauseTask = null;
            }
        }
    }

    public void killConnection(Client client) {
        synchronized (client) {
            // A poll thread ending on hang-up and stop()/shutdown() can both get here; only the
            // first one tears down (a second close could hit an fd number already reused).
            if (client.killed) return;
            client.killed = true;
        }
        client.connected = false;
        cancelPendingPause(client);
        if (this.multithreadedClients) {
            Thread pollThread = client.pollThread;
            if (pollThread != null && Thread.currentThread() != pollThread) {
                client.requestShutdown();
                while (pollThread.isAlive()) {
                    try {
                        pollThread.join();
                    } catch (InterruptedException e) {
                    }
                }
            }
            // Also on the poll thread itself, so e.g. ALSAClient.release() runs when a client hangs up.
            this.connectionHandler.handleConnectionShutdown(client);
            client.pollThread = null;
            closeTrackedFd(client.shutdownFd);
        } else {
            this.connectionHandler.handleConnectionShutdown(client);
            removeFdFromEpoll(this.epollFd, client.clientSocket.fd);
        }
        client.clientSocket.release();
        // Removed before the fd is closed: once closed, accept() may hand the same number to a new
        // client, whose put() must not be undone by this remove.
        synchronized (this.connectedClients) {
            if (this.connectedClients.get(client.clientSocket.fd) == client) {
                this.connectedClients.remove(client.clientSocket.fd);
            }
        }
        closeTrackedFd(client.clientSocket.fd);
    }

    private void shutdown() {
        while (true) {
            Client client;
            synchronized (this.connectedClients) {
                if (this.connectedClients.size() == 0) break;
                client = this.connectedClients.valueAt(this.connectedClients.size() - 1);
            }
            // Outside the lock: killConnection joins the client's poll thread, which may need it.
            killConnection(client);
            synchronized (this.connectedClients) {
                // Never spin on an entry a concurrent teardown left behind.
                int idx = this.connectedClients.indexOfValue(client);
                if (idx >= 0) this.connectedClients.removeAt(idx);
            }
        }
        removeFdFromEpoll(this.epollFd, this.serverFd);
        removeFdFromEpoll(this.epollFd, this.shutdownFd);
        closeTrackedFd(this.serverFd);
        closeTrackedFd(this.shutdownFd);
        closeTrackedFd(this.epollFd);
    }

    public int getInitialInputBufferCapacity() {
        return this.initialInputBufferCapacity;
    }

    public void setInitialInputBufferCapacity(int initialInputBufferCapacity) {
        this.initialInputBufferCapacity = initialInputBufferCapacity;
    }

    public int getInitialOutputBufferCapacity() {
        return this.initialOutputBufferCapacity;
    }

    public void setInitialOutputBufferCapacity(int initialOutputBufferCapacity) {
        this.initialOutputBufferCapacity = initialOutputBufferCapacity;
    }

    /**
     * Runs the connector's threads at this nice value. They sleep in epoll, so a higher priority costs
     * nothing at idle; it lets a request (a frame being presented, audio being written) run as soon as
     * it arrives instead of waiting behind the game's own busy threads on the same core.
     */
    public void setThreadPriority(int threadPriority) {
        this.threadPriority = threadPriority;
    }

    private void applyThreadPriority() {
        if (threadPriority == null) return;
        try {
            android.os.Process.setThreadPriority(threadPriority);
        } catch (RuntimeException e) {
            Log.w(TAG, logPrefix() + " Could not set thread priority " + threadPriority, e);
        }
    }

    public void setMultithreadedClients(boolean multithreadedClients) {
        this.multithreadedClients = multithreadedClients;
    }

    public void setCanReceiveAncillaryMessages(boolean canReceiveAncillaryMessages) {
        this.canReceiveAncillaryMessages = canReceiveAncillaryMessages;
    }

    public int getConnectedClientsCount() {
        synchronized (this.connectedClients) {
            return this.connectedClients.size();
        }
    }

    public Client getConnectedClientAt(int index) {
        synchronized (this.connectedClients) {
            if (index >= 0 && index < this.connectedClients.size()) {
                return this.connectedClients.valueAt(index);
            }
        }
        return null;
    }

    private void requestShutdown() {
        try {
            ByteBuffer data = ByteBuffer.allocateDirect(8);
            data.asLongBuffer().put(1L);
            new ClientSocket(this.shutdownFd).write(data);
        } catch (IOException e) {
        }
    }
}
