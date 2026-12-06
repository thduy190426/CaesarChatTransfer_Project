package com.tcpchat.client;

import com.tcpchat.client.transfer.FileTransferClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ClientConnectionConcurrencyTest {

    private ServerSocket serverSocket;
    private Socket acceptedSocket;
    private ExecutorService executor;
    private ClientConnection clientConnection;

    @BeforeEach
    void setUp() throws Exception {
        serverSocket = new ServerSocket(0);
        executor = Executors.newCachedThreadPool();
        clientConnection = new ClientConnection();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (clientConnection != null) {
            clientConnection.close();
        }
        if (acceptedSocket != null && !acceptedSocket.isClosed()) {
            acceptedSocket.close();
        }
        if (serverSocket != null && !serverSocket.isClosed()) {
            serverSocket.close();
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buffer.write(b);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Reject sendKeyExchange, sendText, and overlapping sendFile during active upload")
    void testSendKeyExchangeAndTextRejectedDuringFileTransfer() throws Exception {
        Future<Socket> acceptFuture = executor.submit(() -> serverSocket.accept());
        clientConnection.connect("127.0.0.1", serverSocket.getLocalPort(), new MessageListener() {
            @Override public void onTextResultReceived(com.tcpchat.common.model.TextResult result) {}
            @Override public void onFileAckReceived(com.tcpchat.common.model.FilePacket ack) {}
            @Override public void onErrorReceived(com.tcpchat.common.model.Message error) {}
            @Override public void onDisconnected() {}
        });
        acceptedSocket = acceptFuture.get(3, TimeUnit.SECONDS);

        File tempFile = File.createTempFile("upload_guard", ".dat");
        tempFile.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(tempFile)) {
            fos.write(new byte[2048]);
        }

        CountDownLatch uploadActive = new CountDownLatch(1);
        CountDownLatch releaseUpload = new CountDownLatch(1);
        Future<?> uploadFuture = executor.submit(() -> {
            clientConnection.sendFile(tempFile, percent -> {
                uploadActive.countDown();
                try {
                    releaseUpload.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            });
            return null;
        });

        assertTrue(uploadActive.await(3, TimeUnit.SECONDS));
        assertThrows(IOException.class, () -> clientConnection.sendKeyExchange(7));
        assertThrows(IOException.class, () -> clientConnection.sendText("Olssv"));
        assertThrows(IOException.class, () -> clientConnection.sendFile(tempFile, null));

        releaseUpload.countDown();
        uploadFuture.get(3, TimeUnit.SECONDS);
        assertFalse(clientConnection.isSendingFile());
    }

    @Test
    @DisplayName("Rapid concurrent sendPong calls never corrupt binary file stream")
    void testConcurrentSendPongNeverCorruptsBinaryStream() throws Exception {
        Future<Socket> acceptFuture = executor.submit(() -> serverSocket.accept());
        clientConnection.connect("127.0.0.1", serverSocket.getLocalPort(), new MessageListener() {
            @Override public void onTextResultReceived(com.tcpchat.common.model.TextResult result) {}
            @Override public void onFileAckReceived(com.tcpchat.common.model.FilePacket ack) {}
            @Override public void onErrorReceived(com.tcpchat.common.model.Message error) {}
            @Override public void onDisconnected() {}
        });
        acceptedSocket = acceptFuture.get(3, TimeUnit.SECONDS);
        acceptedSocket.setSoTimeout(5000);

        byte[] payload = new byte[32769];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i % 251);
        }
        File tempFile = File.createTempFile("upload_pong_race", ".bin");
        tempFile.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(tempFile)) {
            fos.write(payload);
        }

        CountDownLatch uploadStarted = new CountDownLatch(1);
        Future<?> uploadFuture = executor.submit(() -> {
            clientConnection.sendFile(tempFile, percent -> {
                uploadStarted.countDown();
                try {
                    Thread.sleep(20);
                } catch (InterruptedException ignored) {
                }
            });
            return null;
        });

        assertTrue(uploadStarted.await(3, TimeUnit.SECONDS));
        List<Future<?>> pongSpammers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            pongSpammers.add(executor.submit(() -> {
                for (int j = 0; j < 25; j++) {
                    clientConnection.sendPong();
                    try {
                        Thread.sleep(2);
                    } catch (InterruptedException ignored) {
                    }
                }
            }));
        }

        uploadFuture.get(5, TimeUnit.SECONDS);
        for (Future<?> f : pongSpammers) {
            f.get(3, TimeUnit.SECONDS);
        }

        InputStream in = acceptedSocket.getInputStream();
        String header = readLine(in);
        assertTrue(header.contains("\"type\":\"FILE\""));

        byte[] received = in.readNBytes(payload.length);
        assertArrayEquals(payload, received);
        Thread.sleep(50);
        assertEquals(0, in.available());
    }

    @Test
    @DisplayName("Non-existent file throws IOException before writing any header bytes")
    void testNonExistentFileWritesNothingToOutputStream() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileTransferClient client = new FileTransferClient(out);
        File missing = new File("definitely_missing_file_987654.bin");

        assertThrows(IOException.class, () -> client.sendFile(missing, null));
        assertEquals(0, out.size());
    }
}
