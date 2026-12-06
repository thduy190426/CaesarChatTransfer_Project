package com.tcpchat.server;

import com.tcpchat.common.MessageParser;
import com.tcpchat.common.Protocol;
import com.tcpchat.common.crypto.CaesarCipher;
import com.tcpchat.common.model.Message;
import com.tcpchat.common.model.TextResult;
import com.tcpchat.server.db.DatabaseManager;
import com.tcpchat.server.db.MessageRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Broadcast Integration Test (com.tcpchat.server.TCPServer)")
class BroadcastIntegrationTest {

    private static final String H2_DRIVER = "org.h2.Driver";
    private static final String H2_URL = "jdbc:h2:mem:broadcast_test;DB_CLOSE_DELAY=-1;MODE=MySQL";

    private DatabaseManager dbManager;
    private MessageRepository messageRepo;
    private TCPServer server;
    private ExecutorService serverExecutor;
    private int serverPort;

    @BeforeEach
    void setUp() throws Exception {
        dbManager = DatabaseManager.getInstance();
        dbManager.initPool(H2_URL, "sa", "", H2_DRIVER, 5);
        messageRepo = new MessageRepository(dbManager);

        Connection conn = dbManager.getConnection();
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS clients ("
                    + "client_id INT AUTO_INCREMENT PRIMARY KEY, "
                    + "ip_address VARCHAR(45) NOT NULL, "
                    + "port INT NOT NULL, "
                    + "status VARCHAR(20) DEFAULT 'CONNECTED', "
                    + "connected_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "last_active_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            stmt.execute("CREATE TABLE IF NOT EXISTS messages ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "client_ip VARCHAR(45) NOT NULL, "
                    + "cipher_text TEXT NOT NULL, "
                    + "shift_key INT NOT NULL, "
                    + "plain_text TEXT NOT NULL, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            stmt.execute("CREATE TABLE IF NOT EXISTS char_frequencies ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "message_id BIGINT NOT NULL, "
                    + "ch CHAR(1) NOT NULL, "
                    + "frequency INT NOT NULL)");
            stmt.execute("DELETE FROM char_frequencies");
            stmt.execute("DELETE FROM messages");
            stmt.execute("DELETE FROM clients");
        } finally {
            dbManager.releaseConnection(conn);
        }

        server = new TCPServer(0);
        serverExecutor = Executors.newSingleThreadExecutor();
        serverExecutor.submit(server::start);

        long deadline = System.currentTimeMillis() + 5000;
        while ((!server.isRunning() || server.getLocalPort() <= 0) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(server.isRunning(), "TCPServer phải đang chạy");
        serverPort = server.getLocalPort();
        assertTrue(serverPort > 0, "TCPServer phải mở port hợp lệ");
    }

    @AfterEach
    void tearDown() throws Exception {
        if (server != null) {
            server.stop();
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
        if (dbManager != null && dbManager.isInitialized()) {
            Connection conn = dbManager.getConnection();
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("DROP TABLE IF EXISTS char_frequencies");
                stmt.execute("DROP TABLE IF EXISTS messages");
                stmt.execute("DROP TABLE IF EXISTS clients");
            } finally {
                dbManager.releaseConnection(conn);
            }
            dbManager.closePool();
        }
    }

    @Test
    @DisplayName("Hai Client kết nối cùng Server có thể gửi & nhận tin nhắn Broadcast hai chiều và lưu DB")
    void testTwoClientsBroadcastBidirectionalAndPersistToDb() throws Exception {
        try (Socket socketA = new Socket("127.0.0.1", serverPort);
             Socket socketB = new Socket("127.0.0.1", serverPort)) {

            socketA.setSoTimeout(5000);
            socketB.setSoTimeout(5000);

            PrintWriter outA = new PrintWriter(new OutputStreamWriter(socketA.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader inA = new BufferedReader(new InputStreamReader(socketA.getInputStream(), StandardCharsets.UTF_8));

            PrintWriter outB = new PrintWriter(new OutputStreamWriter(socketB.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader inB = new BufferedReader(new InputStreamReader(socketB.getInputStream(), StandardCharsets.UTF_8));

            // Chờ cả hai client được đăng ký vào activeClients trên Server
            Thread.sleep(250);

            // Client A gửi "Hello" với key = 7
            String cipherA = CaesarCipher.encrypt("Hello", 7);
            Message msgA = new Message(Protocol.TYPE_TEXT);
            msgA.setCipherText(cipherA);
            msgA.setKey(7);
            outA.println(MessageParser.toJson(msgA));

            // Cả A và B đều phải nhận TEXT_RESULT
            TextResult resA1 = MessageParser.parseTextResult(inA.readLine());
            TextResult resB1 = MessageParser.parseTextResult(inB.readLine());

            assertNotNull(resA1);
            assertEquals("Hello", resA1.getPlainText());
            assertEquals(Boolean.FALSE, resA1.getBroadcast());
            assertEquals(7, resA1.getKey());
            assertEquals(cipherA, resA1.getCipherText());

            assertNotNull(resB1);
            assertEquals("Hello", resB1.getPlainText());
            assertEquals(Boolean.TRUE, resB1.getBroadcast());
            assertNotNull(resB1.getSender());
            assertEquals(2, resB1.getFrequency().get('l'));

            // Client B trả lời "Hi" với key = 3
            String cipherB = CaesarCipher.encrypt("Hi", 3);
            Message msgB = new Message(Protocol.TYPE_TEXT);
            msgB.setCipherText(cipherB);
            msgB.setKey(3);
            outB.println(MessageParser.toJson(msgB));

            TextResult resB2 = MessageParser.parseTextResult(inB.readLine());
            TextResult resA2 = MessageParser.parseTextResult(inA.readLine());

            assertNotNull(resB2);
            assertEquals("Hi", resB2.getPlainText());
            assertEquals(Boolean.FALSE, resB2.getBroadcast());

            assertNotNull(resA2);
            assertEquals("Hi", resA2.getPlainText());
            assertEquals(Boolean.TRUE, resA2.getBroadcast());
            assertNotNull(resA2.getSender());
            assertNotEquals(resB1.getSender(), resA2.getSender(), "Sender ID của A và B phải khác nhau");

            // Kiểm tra DB lưu đủ 2 tin nhắn
            Thread.sleep(200);
            List<MessageRepository.MessageRecord> saved = messageRepo.getAllMessages();
            assertEquals(2, saved.size(), "Cả 2 tin nhắn Broadcast phải được lưu trong DB");
        }
    }
}
