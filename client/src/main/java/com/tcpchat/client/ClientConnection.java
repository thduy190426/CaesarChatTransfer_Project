package com.tcpchat.client;

import com.tcpchat.common.MessageParser;
import com.tcpchat.common.Protocol;
import com.tcpchat.common.model.Message;
import com.tcpchat.client.transfer.FileTransferClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

public class ClientConnection {
    private static final Logger logger = LoggerFactory.getLogger(ClientConnection.class);

    private Socket socket;
    private OutputStream out;
    private MessageReceiver receiver;
    private FileTransferClient fileTransferClient;
    private int currentKey = -1;
    private final AtomicBoolean isSendingFile = new AtomicBoolean(false);
    private final ReentrantLock writeLock = new ReentrantLock();

    public void connect(String host, int port, MessageListener listener) throws IOException {
        socket = new Socket(host, port);
        out = socket.getOutputStream();

        receiver = new MessageReceiver(socket.getInputStream(), this, listener);
        Thread receiverThread = new Thread(receiver);
        receiverThread.setDaemon(true);
        receiverThread.start();
        
        fileTransferClient = new FileTransferClient(out);
        logger.info("Successfully connected to {}:{}", host, port);
    }

    public boolean isSendingFile() {
        return isSendingFile.get();
    }

    public void sendKeyExchange(int key) throws IOException {
        if (isSendingFile.get()) {
            throw new IOException("Cannot send key exchange while file transfer is in progress");
        }
        writeLock.lock();
        try {
            if (isSendingFile.get()) {
                throw new IOException("Cannot send key exchange while file transfer is in progress");
            }
            this.currentKey = key;
            Message msg = new Message(Protocol.TYPE_KEY_EXCHANGE);
            msg.setKey(key);
            writeJsonLocked(MessageParser.toJson(msg));
        } finally {
            writeLock.unlock();
        }
    }

    public void sendText(String cipherText) throws IOException {
        if (isSendingFile.get()) {
            throw new IOException("Cannot send text while file transfer is in progress");
        }
        writeLock.lock();
        try {
            if (isSendingFile.get()) {
                throw new IOException("Cannot send text while file transfer is in progress");
            }
            Message msg = new Message(Protocol.TYPE_TEXT);
            msg.setCipherText(cipherText);
            msg.setKey(currentKey);
            writeJsonLocked(MessageParser.toJson(msg));
        } finally {
            writeLock.unlock();
        }
    }

    public void sendPong() {
        if (isSendingFile.get() || !writeLock.tryLock()) {
            logger.debug("Skipping PONG because file transfer is in progress");
            return;
        }
        try {
            if (isSendingFile.get()) {
                logger.debug("Skipping PONG because file transfer is in progress");
                return;
            }
            Message pong = new Message(Protocol.TYPE_PONG);
            writeJsonLocked(MessageParser.toJson(pong));
        } catch (IOException e) {
            logger.warn("Failed to send PONG", e);
        } finally {
            writeLock.unlock();
        }
    }

    public void sendFile(File file, ProgressListener listener) throws IOException {
        if (fileTransferClient == null) {
            return;
        }
        if (!isSendingFile.compareAndSet(false, true)) {
            throw new IOException("A file transfer is already in progress");
        }
        writeLock.lock();
        try {
            fileTransferClient.sendFile(file, listener);
        } finally {
            isSendingFile.set(false);
            writeLock.unlock();
        }
    }

    private void writeJsonLocked(String json) throws IOException {
        if (socket != null && !socket.isClosed()) {
            out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    public void close() {
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
            if (receiver != null) {
                receiver.stop();
            }
            logger.info("Disconnected from server");
        } catch (IOException e) {
            logger.error("Error closing connection", e);
        }
    }
}
