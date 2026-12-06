package com.tcpchat.server;

import com.tcpchat.common.MessageParser;
import com.tcpchat.common.Protocol;
import com.tcpchat.common.analysis.CharFrequencyAnalyzer;
import com.tcpchat.common.crypto.CaesarCipher;
import com.tcpchat.common.model.Message;
import com.tcpchat.common.model.TextResult;
import com.tcpchat.server.db.ClientRepository;
import com.tcpchat.server.db.MessageRepository;
import com.tcpchat.server.transfer.FileReceiverHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public class ClientHandlerThread implements Runnable {
    private static final Logger logger = LoggerFactory.getLogger(ClientHandlerThread.class);

    private final Socket clientSocket;
    private final TCPServer server;
    private InputStream in;
    private OutputStream out;
    private volatile boolean isRunning = true;
    private volatile boolean isReceivingFile = false;
    private volatile long lastPongTime;
    private Integer caesarKey = null;
    private final AtomicBoolean cleanedUp = new AtomicBoolean(false);
    
    private final MessageRepository messageRepo;
    private final ClientRepository clientRepo;

    public ClientHandlerThread(Socket socket, TCPServer server) {
        this.clientSocket = socket;
        this.server = server;
        this.lastPongTime = System.currentTimeMillis();
        this.messageRepo = new MessageRepository();
        this.clientRepo = new ClientRepository();
    }

    public String getClientId() {
        return clientSocket.getInetAddress().getHostAddress() + ":" + clientSocket.getPort();
    }

    public void updateLastActiveTime() {
        this.lastPongTime = System.currentTimeMillis();
    }

    @Override
    public void run() {
        String clientIp = clientSocket.getInetAddress().getHostAddress();
        int port = clientSocket.getPort();
        
        try {
            in = clientSocket.getInputStream();
            out = clientSocket.getOutputStream();

            clientRepo.saveOrUpdateClient(clientIp, port, "CONNECTED");

            while (isRunning) {
                String line = readLineSafe(in);
                if (line == null) {
                    break; 
                }

                if (line.trim().isEmpty()) continue;

                try {
                    Message msg = MessageParser.parseMessage(line);
                    if (msg == null || msg.getType() == null) continue;

                    switch (msg.getType()) {
                        case Protocol.TYPE_KEY_EXCHANGE:
                            if (msg.getKey() != null && msg.getKey() >= 1 && msg.getKey() <= 25) {
                                this.caesarKey = msg.getKey();
                            }
                            logger.info("Received KEY_EXCHANGE from {}: key={}", clientIp, msg.getKey());
                            break;

                        case Protocol.TYPE_TEXT:
                            handleTextMessage(clientIp, msg);
                            break;

                        case Protocol.TYPE_FILE:
                            logger.info("Received FILE transfer request from {}", clientIp);
                            isReceivingFile = true;
                            try {
                                FileReceiverHandler fileHandler = new FileReceiverHandler(in, out, clientIp, this);
                                fileHandler.receiveFile(line); 
                            } finally {
                                isReceivingFile = false;
                                this.lastPongTime = System.currentTimeMillis();
                            }
                            break;

                        case Protocol.TYPE_PONG:
                            lastPongTime = System.currentTimeMillis();
                            break;

                        default:
                            logger.warn("Unknown message type: {}", msg.getType());
                            break;
                    }
                } catch (Exception e) {
                    logger.warn("Ignored invalid message from client {}: {}", clientIp, e.getMessage());
                }
            }
        } catch (IOException e) {
            logger.warn("Error reading data from client {}: {}", clientIp, e.getMessage());
        } finally {
            cleanup(clientIp);
        }
    }

    private void handleTextMessage(String clientIp, Message msg) {
        try {
            Integer key = msg.getKey() != null ? msg.getKey() : this.caesarKey;
            if (key == null || key < 1 || key > 25) {
                sendError("Khóa Caesar (key) phải nằm trong khoảng 1 đến 25");
                return;
            }
            if (msg.getCipherText() == null || msg.getCipherText().isEmpty()) {
                sendError("Nội dung tin nhắn (cipherText) không được rỗng");
                return;
            }

            String plainText = CaesarCipher.decrypt(msg.getCipherText(), key);
            Map<Character, Integer> freq = CharFrequencyAnalyzer.analyze(plainText);
            long msgId = messageRepo.saveMessage(clientIp, msg.getCipherText(), key, plainText, freq);
            if (msgId < 0) {
                logger.warn("Failed to save message to database for client {}", getClientId());
            }

            String senderId = getClientId();
            TextResult senderResult = new TextResult(plainText, freq);
            senderResult.setSender(senderId);
            senderResult.setCipherText(msg.getCipherText());
            senderResult.setKey(key);
            senderResult.setBroadcast(false);

            TextResult broadcastResult = new TextResult(plainText, freq);
            broadcastResult.setSender(senderId);
            broadcastResult.setCipherText(msg.getCipherText());
            broadcastResult.setKey(key);
            broadcastResult.setBroadcast(true);

            if (server != null) {
                server.broadcast(MessageParser.toJson(senderResult), MessageParser.toJson(broadcastResult), this);
            } else {
                sendMessage(MessageParser.toJson(senderResult));
            }

        } catch (Exception e) {
            logger.error("Error handling TEXT message", e);
            sendError("Lỗi server: " + e.getMessage());
        }
    }

    public void sendPing() {
        if (isReceivingFile) {
            return;
        }
        Message ping = new Message(Protocol.TYPE_PING);
        sendMessage(MessageParser.toJson(ping));
    }

    public void checkAlive() {
        if (isReceivingFile) {
            if (System.currentTimeMillis() - lastPongTime > 60000) {
                logger.warn("Client {} stalled during file transfer (>60s without data). Disconnecting...", clientSocket.getInetAddress().getHostAddress());
                cleanup(clientSocket.getInetAddress().getHostAddress());
            }
            return;
        }
        if (System.currentTimeMillis() - lastPongTime > 30000) {
            logger.warn("Client {} did not respond to Heartbeat. Disconnecting...", clientSocket.getInetAddress().getHostAddress());
            cleanup(clientSocket.getInetAddress().getHostAddress());
        }
    }

    public synchronized void sendMessage(String json) {
        try {
            if (isRunning && !clientSocket.isClosed() && out != null) {
                out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException e) {
            logger.error("Error sending data to client", e);
            cleanup(clientSocket.getInetAddress().getHostAddress());
        }
    }

    private void sendError(String errorMsg) {
        Message err = new Message(Protocol.TYPE_ERROR);
        err.setMessage(errorMsg);
        sendMessage(MessageParser.toJson(err));
    }

    private void cleanup(String clientIp) {
        if (!cleanedUp.compareAndSet(false, true)) {
            return;
        }
        isRunning = false;
        if (server != null) {
            server.removeClient(this);
        }
        clientRepo.updateClientStatus(clientIp, clientSocket.getPort(), "DISCONNECTED");
        try {
            if (clientSocket != null && !clientSocket.isClosed()) {
                clientSocket.close();
            }
        } catch (IOException e) {
            logger.error("Error closing client socket", e);
        }
        logger.info("Disconnected from client {}", clientIp);
    }

    private String readLineSafe(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                buffer.write(b);
            }
        }
        if (buffer.size() == 0 && b == -1) {
            return null; 
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
}
