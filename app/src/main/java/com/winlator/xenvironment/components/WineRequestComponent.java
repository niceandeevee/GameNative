package com.winlator.xenvironment.components;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import com.winlator.PrefManager;
import com.winlator.xenvironment.EnvironmentComponent;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class WineRequestComponent extends EnvironmentComponent {
    abstract class RequestCodes {
        static final int OPEN_URL = 1;
        //static final int GET_WINE_CLIPBOARD = 2;
        //static final int SET_WINE_CLIPBAORD = 3;
    }

    private ServerSocket serverSocket;
    private volatile boolean isRunning = false;
    private ExecutorService executor;

    private boolean openWithAndroidBrowser = false;

    public WineRequestComponent() {
        this.openWithAndroidBrowser = PrefManager.getBoolean("open_web_links_externally", true);

    }

    public void start() {
        isRunning = true;
        executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                serverSocket = new ServerSocket(20000, 50, InetAddress.getLocalHost());
                while (isRunning) {
                    // One bad or stalled client must not end the accept loop for the rest of the session.
                    try (Socket socket = serverSocket.accept()) {
                        socket.setSoTimeout(10000);
                        DataInputStream inputStream = new DataInputStream(socket.getInputStream());
                        DataOutputStream outputStream = new DataOutputStream(socket.getOutputStream());
                        int requestCode = inputStream.readInt();
                        handleRequest(inputStream, outputStream, requestCode);
                    } catch (Exception e) {
                        if (!isRunning || serverSocket.isClosed()) break;
                        Log.w("WineRequestComponent", "Dropped a bad request: " + e);
                    }
                }
            } catch (IOException e) {
            }
        });
    }

    public void stop() {
        isRunning = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException e) {
            }
        }
        if (executor != null) {
            executor.shutdown();
        }
    }

    public void handleRequest(DataInputStream inputStream, DataOutputStream outputStream, int requestCode) throws IOException {
        switch(requestCode) {
            case RequestCodes.OPEN_URL:
                openURL(inputStream, outputStream);
                break;
//            case RequestCodes.GET_WINE_CLIPBOARD:
//                getWineClipboard(inputStream, outputStream);
//                break;
//            case RequestCodes.SET_WINE_CLIPBAORD:
//                setWineClipboard(inputStream, outputStream);
//                break;
        }
    }

    private void openURL(DataInputStream inputStream, DataOutputStream outputStream) throws IOException {
        Context context = environment.getContext();

        int messageLength = inputStream.readInt();
        if (messageLength <= 0 || messageLength > 65536) {
            throw new IOException("Invalid OPEN_URL length " + messageLength);
        }
        byte[] data = new byte[messageLength];
        inputStream.readFully(data);
        String url = new String(data, "UTF-8");

        if (openWithAndroidBrowser) {
            Log.d("WineRequestComponent", "Received request code OPEN_URL with url " + url.substring(0, Math.min(url.length(), 20)));
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(intent);
            } catch (Exception e) {
                // No app handles the link (ActivityNotFoundException) or the start was refused.
                Log.w("WineRequestComponent", "Could not open the link: " + e);
            }
        }
    }

}
