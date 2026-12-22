package com.winlator.steampipeserver;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class SteamPipeServer {
    private static final int PORT = 34865;
    private volatile ServerSocket serverSocket;
    private volatile boolean running;
    // Connected clients, closed by stop() to wake their blocked reads.
    private final java.util.Set<Socket> clients = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private int readNetworkInt(DataInputStream input) throws IOException {
        return Integer.reverseBytes(input.readInt());
    }

    private void writeNetworkInt(DataOutputStream output, int value) throws IOException {
        output.writeInt(Integer.reverseBytes(value));
    }

    public synchronized void start() {
        stop();
        // The (still unbound) socket is created here, not in the thread, so a stop() right after
        // start() always has it to close; the thread then fails its bind/accept and ends instead of
        // listening on with nothing left to stop it.
        final ServerSocket ss;
        try {
            ss = new ServerSocket();
        } catch (IOException e) {
            Log.e("SteamPipeServer", "Server error", e);
            return;
        }
        serverSocket = ss;
        running = true;
        new Thread(() -> {
            try {
                ss.setReuseAddress(true);
                // Loopback only: the Wine-side steam_api connects to 127.0.0.1, so no need to expose the port on Wi-Fi.
                // Bind 127.0.0.1 itself: Android's getLoopbackAddress() is ::1, which 127.0.0.1 cannot reach.
                ss.bind(new InetSocketAddress(InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1}), PORT));
                Log.d("SteamPipeServer", "Server started on port " + PORT);

                while (running && !ss.isClosed()) {
                    Socket clientSocket = ss.accept();
                    // clientSocket.setTcpNoDelay(true);
                    // clientSocket.setSoTimeout(5000);  // 5 second timeout
                    handleClient(clientSocket);
                }
            } catch (IOException e) {
                // stop() closes the socket to end accept(); only a failure while running is an error.
                if (running) Log.e("SteamPipeServer", "Server error", e);
            }
        }).start();
    }

    private void handleClient(Socket clientSocket) {
        clients.add(clientSocket);
        new Thread(() -> {
            try {
                DataInputStream input = new DataInputStream(
                        new BufferedInputStream(clientSocket.getInputStream()));
                DataOutputStream output = new DataOutputStream(
                        new BufferedOutputStream(clientSocket.getOutputStream()));

                // Blocking reads: the old loop polled input.available() with no wait and spun a whole
                // core for as long as a client stayed connected.
                while (running && !clientSocket.isClosed()) {
                    int messageType;
                    try {
                        messageType = readNetworkInt(input);
                    } catch (java.io.EOFException e) {
                        break;
                    }

                    switch (messageType) {
                        case RequestCodes.MSG_INIT:
                            Log.d("SteamPipeServer", "Received MSG_INIT");
                            writeNetworkInt(output, 1);
                            output.flush();
                            break;
                        case RequestCodes.MSG_SHUTDOWN:
                            Log.d("SteamPipeServer", "Received MSG_SHUTDOWN");
                            clientSocket.close();
                            break;
                        case RequestCodes.MSG_RESTART_APP:
                            Log.d("SteamPipeServer", "Received MSG_RESTART_APP");
                            input.readInt(); // app id
                            writeNetworkInt(output, 0); // Send restart not needed
                            output.flush();
                            break;
                        case RequestCodes.MSG_IS_RUNNING:
                            Log.d("SteamPipeServer", "Received MSG_IS_RUNNING");
                            writeNetworkInt(output, 1); // Send Steam running status
                            output.flush();
                            break;
                        case RequestCodes.MSG_REGISTER_CALLBACK:
                            Log.d("SteamPipeServer", "Received MSG_REGISTER_CALLBACK");
                            break;
                        case RequestCodes.MSG_UNREGISTER_CALLBACK:
                            Log.d("SteamPipeServer", "Received MSG_UNREGISTER_CALLBACK");
                            break;
                        case RequestCodes.MSG_RUN_CALLBACKS:
                            Log.d("SteamPipeServer", "Received MSG_RUN_CALLBACKS");
                            break;
                        default:
                            Log.w("SteamPipeServer", "Unknown message type: " + messageType);
                            break;
                    }
                }
            } catch (IOException e) {
                if (running && !clientSocket.isClosed()) Log.e("SteamPipeServer", "Client handler error", e);
            } finally {
                clients.remove(clientSocket);
                try {
                    clientSocket.close();
                } catch (IOException ignored) {
                }
            }
        }).start();
    }

    public synchronized void stop() {
        running = false;
        for (Socket client : clients) {
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
        clients.clear();
        try {
            if (serverSocket != null) {
                serverSocket.close();
                serverSocket = null;
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}
