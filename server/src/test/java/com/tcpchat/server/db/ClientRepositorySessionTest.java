package com.tcpchat.server.db;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClientRepositorySessionTest {

    private static final String H2_URL = "jdbc:h2:mem:client_repo_session_test;DB_CLOSE_DELAY=-1;MODE=MySQL";
    private static final String H2_DRIVER = "org.h2.Driver";

    private DatabaseManager dbManager;
    private ClientRepository clientRepository;

    @BeforeEach
    void setUp() throws Exception {
        dbManager = DatabaseManager.getInstance();
        dbManager.initPool(H2_URL, "sa", "", H2_DRIVER, 3);
        clientRepository = new ClientRepository(dbManager);

        Connection conn = dbManager.getConnection();
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS clients ("
                    + "client_id INT AUTO_INCREMENT PRIMARY KEY, "
                    + "ip_address VARCHAR(45) NOT NULL, "
                    + "port INT NOT NULL, "
                    + "status VARCHAR(20) DEFAULT 'CONNECTED', "
                    + "connected_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "last_active_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);");
            stmt.execute("DELETE FROM clients;");
        } finally {
            dbManager.releaseConnection(conn);
        }
    }

    @AfterEach
    void tearDown() {
        dbManager.closePool();
    }

    @Test
    @DisplayName("Disconnecting one client behind shared IP updates only its own port row")
    void testUpdateClientStatusByIpAndPortLeavesSiblingSessionsConnected() throws Exception {
        String sharedIp = "42.118.44.65";
        assertTrue(clientRepository.saveOrUpdateClient(sharedIp, 50543, "CONNECTED"));
        assertTrue(clientRepository.saveOrUpdateClient(sharedIp, 59039, "CONNECTED"));
        assertTrue(clientRepository.saveOrUpdateClient(sharedIp, 59042, "CONNECTED"));

        boolean updated = clientRepository.updateClientStatus(sharedIp, 50543, "DISCONNECTED");
        assertTrue(updated);

        Map<Integer, String> statusByPort = new HashMap<>();
        Connection conn = dbManager.getConnection();
        try (PreparedStatement stmt = conn.prepareStatement("SELECT port, status FROM clients WHERE ip_address = ?")) {
            stmt.setString(1, sharedIp);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    statusByPort.put(rs.getInt("port"), rs.getString("status"));
                }
            }
        } finally {
            dbManager.releaseConnection(conn);
        }

        assertEquals("DISCONNECTED", statusByPort.get(50543));
        assertEquals("CONNECTED", statusByPort.get(59039));
        assertEquals("CONNECTED", statusByPort.get(59042));
    }
}
