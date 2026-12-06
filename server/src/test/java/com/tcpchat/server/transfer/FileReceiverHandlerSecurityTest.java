package com.tcpchat.server.transfer;

import com.tcpchat.common.MessageParser;
import com.tcpchat.common.Protocol;
import com.tcpchat.common.model.FilePacket;
import com.tcpchat.common.model.Message;
import com.tcpchat.server.config.ServerConfig;
import com.tcpchat.server.db.DatabaseManager;
import com.tcpchat.server.db.FileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class FileReceiverHandlerSecurityTest {

    private static final String H2_URL = "jdbc:h2:mem:file_receiver_security_test;DB_CLOSE_DELAY=-1;MODE=MySQL";
    private static final String H2_DRIVER = "org.h2.Driver";

    private DatabaseManager dbManager;
    private FileRepository fileRepo;

    @BeforeEach
    void setUp() throws Exception {
        File uploadDir = new File("uploads");
        if (!uploadDir.exists()) {
            uploadDir.mkdirs();
        }

        dbManager = DatabaseManager.getInstance();
        dbManager.initPool(H2_URL, "sa", "", H2_DRIVER, 3);
        fileRepo = new FileRepository(dbManager);

        Connection conn = dbManager.getConnection();
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS file_transfers ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "file_name VARCHAR(255) NOT NULL, "
                    + "file_size BIGINT NOT NULL, "
                    + "mime_type VARCHAR(100), "
                    + "saved_path VARCHAR(500), "
                    + "status VARCHAR(20) DEFAULT 'SUCCESS', "
                    + "transfer_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            stmt.execute("DELETE FROM file_transfers;");
        } finally {
            dbManager.releaseConnection(conn);
        }
    }

    @AfterEach
    void tearDown() {
        File uploadDir = new File("uploads");
        if (uploadDir.exists()) {
            File[] files = uploadDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    file.delete();
                }
            }
        }
        if (dbManager != null) {
            dbManager.closePool();
        }
    }

    @Test
    @DisplayName("Reject path traversal filenames ('../' and subpaths) with ERROR message")
    void testRejectsPathTraversalFileName() {
        String[] badNames = {"../evil.txt", "dir/evil.txt", "dir\\evil.txt"};
        for (String badName : badNames) {
            FilePacket header = new FilePacket(Protocol.TYPE_FILE);
            header.setFileName(badName);
            header.setFileSize(5L);
            header.setMimeType("text/plain");

            ByteArrayInputStream in = new ByteArrayInputStream("Hello".getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream out = new ByteArrayOutputStream();

            FileReceiverHandler handler = new FileReceiverHandler(in, out, "127.0.0.1");
            handler.receiveFile(MessageParser.toJson(header));

            String response = out.toString(StandardCharsets.UTF_8).trim();
            Message err = MessageParser.parseMessage(response);
            assertEquals(Protocol.TYPE_ERROR, err.getType());
            assertNotNull(err.getMessage());
            assertTrue(fileRepo.getAllFileTransfers().isEmpty());
            assertFalse(new File("evil.txt").exists());
        }
    }

    @Test
    @DisplayName("Reject blank filename with ERROR message")
    void testRejectsBlankFileName() {
        FilePacket header = new FilePacket(Protocol.TYPE_FILE);
        header.setFileName("   ");
        header.setFileSize(5L);

        ByteArrayInputStream in = new ByteArrayInputStream("Hello".getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileReceiverHandler handler = new FileReceiverHandler(in, out, "127.0.0.1");
        handler.receiveFile(MessageParser.toJson(header));

        Message err = MessageParser.parseMessage(out.toString(StandardCharsets.UTF_8).trim());
        assertEquals(Protocol.TYPE_ERROR, err.getType());
        assertNotNull(err.getMessage());
        assertTrue(fileRepo.getAllFileTransfers().isEmpty());
    }

    @Test
    @DisplayName("Reject non-positive and oversized fileSize without creating files")
    void testRejectsNonPositiveAndOversizedFileSize() {
        long[] badSizes = {0L, -10L, ServerConfig.MAX_FILE_SIZE + 1};
        for (long badSize : badSizes) {
            FilePacket header = new FilePacket(Protocol.TYPE_FILE);
            header.setFileName("test.bin");
            header.setFileSize(badSize);

            ByteArrayInputStream in = new ByteArrayInputStream(new byte[16]);
            ByteArrayOutputStream out = new ByteArrayOutputStream();

            FileReceiverHandler handler = new FileReceiverHandler(in, out, "127.0.0.1");
            handler.receiveFile(MessageParser.toJson(header));

            Message err = MessageParser.parseMessage(out.toString(StandardCharsets.UTF_8).trim());
            assertEquals(Protocol.TYPE_ERROR, err.getType());
            assertNotNull(err.getMessage());
            assertTrue(fileRepo.getAllFileTransfers().isEmpty());
        }
    }

    @Test
    @DisplayName("Successful upload includes fileName in FILE_ACK and leaves zero .tmp files")
    void testSuccessAckIncludesFileNameAndNoTmpFileRemains() {
        FilePacket header = new FilePacket(Protocol.TYPE_FILE);
        header.setFileName("report 2026.txt");
        header.setFileSize(7L);
        header.setMimeType("text/plain");

        ByteArrayInputStream in = new ByteArrayInputStream("Payload".getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileReceiverHandler handler = new FileReceiverHandler(in, out, "127.0.0.1");
        handler.receiveFile(MessageParser.toJson(header));

        FilePacket ack = MessageParser.parseFilePacket(out.toString(StandardCharsets.UTF_8).trim());
        assertEquals(Protocol.TYPE_FILE_ACK, ack.getType());
        assertEquals("report 2026.txt", ack.getFileName());
        assertEquals("OK", ack.getStatus());
        assertNotNull(ack.getSavedPath());

        File[] tmpFiles = new File("uploads").listFiles((dir, name) -> name.endsWith(".tmp"));
        assertNotNull(tmpFiles);
        assertEquals(0, tmpFiles.length);
    }

    @Test
    @DisplayName("Interrupted transfer sends Message ERROR with non-null message and removes .tmp file")
    void testInterruptedTransferErrorMessageFieldReadableByClient() {
        FilePacket header = new FilePacket(Protocol.TYPE_FILE);
        header.setFileName("broken.dat");
        header.setFileSize(4096L);

        ByteArrayInputStream in = new ByteArrayInputStream(new byte[128]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileReceiverHandler handler = new FileReceiverHandler(in, out, "127.0.0.1");
        handler.receiveFile(MessageParser.toJson(header));

        Message err = MessageParser.parseMessage(out.toString(StandardCharsets.UTF_8).trim());
        assertEquals(Protocol.TYPE_ERROR, err.getType());
        assertNotNull(err.getMessage());

        File[] remaining = new File("uploads").listFiles((dir, name) -> name.contains("broken.dat"));
        assertNotNull(remaining);
        assertEquals(0, remaining.length);
    }
}
