package com.tcpchat.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

public class TCPServer {
    private static final Logger logger = LoggerFactory.getLogger(TCPServer.class);
    private final int port;
    private ServerSocket serverSocket;
    private ExecutorService threadPool;
    private volatile boolean isRunning;
    private List<ClientHandlerThread> activeClients;

    public TCPServer(int port) {
        this.port = port;
        
        this.threadPool = Executors.newFixedThreadPool(50);
        this.activeClients = new CopyOnWriteArrayList<>();
    }

    public void start() {
        try {
            serverSocket = new ServerSocket(port);
            isRunning = true;
            logger.info("TCP Server listening on port: {}", port);

            
            startHeartbeatThread();

            while (isRunning) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    logger.info("New client connected from IP: {}", clientSocket.getInetAddress().getHostAddress());
                    
                    ClientHandlerThread clientHandler = new ClientHandlerThread(clientSocket, this);
                    activeClients.add(clientHandler);
                    threadPool.execute(clientHandler);
                } catch (IOException e) {
                    if (isRunning) {
                        logger.error("Error accepting client connection", e);
                    }
                }
            }
        } catch (IOException e) {
            logger.error("Failed to start server on port {}", port, e);
        } finally {
            stop();
        }
    }

    public void stop() {
        isRunning = false;
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
            if (threadPool != null && !threadPool.isShutdown()) {
                threadPool.shutdown();
                try {
                    if (!threadPool.awaitTermination(5, TimeUnit.SECONDS)) {
                        threadPool.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    threadPool.shutdownNow();
                }
            }
            logger.info("TCP Server stopped.");
        } catch (IOException e) {
            logger.error("Error closing ServerSocket", e);
        }
    }

    private void startHeartbeatThread() {
        Thread heartbeatThread = new Thread(() -> {
            while (isRunning) {
                try {
                    Thread.sleep(10000); 
                    for (ClientHandlerThread client : activeClients) {
                        client.sendPing();
                        client.checkAlive();
                    }
                } catch (InterruptedException e) {
                    logger.warn("Heartbeat thread interrupted", e);
                    break;
                }
            }
        });
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
    }

    public void removeClient(ClientHandlerThread client) {
        activeClients.remove(client);
    }

    public void broadcast(String senderJson, String othersJson, ClientHandlerThread sender) {
        boolean sentToSender = false;
        for (ClientHandlerThread client : activeClients) {
            if (client == sender) {
                client.sendMessage(senderJson);
                sentToSender = true;
            } else {
                client.sendMessage(othersJson);
            }
        }
        if (!sentToSender && sender != null) {
            sender.sendMessage(senderJson);
        }
    }

    public boolean isRunning() {
        return isRunning;
    }

    public int getLocalPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : port;
    }
}
