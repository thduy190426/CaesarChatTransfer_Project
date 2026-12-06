package com.tcpchat.server.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;


public class DatabaseManager {

    private static final Logger logger = LoggerFactory.getLogger(DatabaseManager.class);
    private static DatabaseManager instance;

    private static final int DEFAULT_POOL_SIZE = 5;
    private static final long BORROW_TIMEOUT_SECONDS = 10;
    private volatile ArrayBlockingQueue<Connection> connectionPool;
    private final AtomicInteger createdConnections = new AtomicInteger(0);
    
    private String url;
    private String username;
    private String password;
    private String driverClass;
    private int poolSize;
    private boolean initialized = false;

    
    private DatabaseManager() {
        this.connectionPool = new ArrayBlockingQueue<>(DEFAULT_POOL_SIZE);
    }

    
    public static synchronized DatabaseManager getInstance() {
        if (instance == null) {
            instance = new DatabaseManager();
        }
        return instance;
    }

    
    public synchronized void initPool() {
        if (initialized) {
            logger.info("DatabaseManager Connection Pool already initialized.");
            return;
        }

        Properties props = new Properties();
        File configFile = resolveExternalConfigFile();
        if (configFile != null && configFile.exists()) {
            try (InputStream input = new FileInputStream(configFile)) {
                props.load(input);
                logger.info("Loaded database configuration from external file: {}", configFile.getAbsolutePath());
            } catch (Exception e) {
                logger.warn("Error reading external db.properties ({}): {}", configFile.getAbsolutePath(), e.getMessage());
            }
        } else {
            try (InputStream input = getClass().getClassLoader().getResourceAsStream("db.properties")) {
                if (input != null) {
                    props.load(input);
                    logger.info("Loaded database configuration from classpath db.properties");
                }
            } catch (Exception e) {
                logger.warn("Could not load db.properties from classpath, using defaults: {}", e.getMessage());
            }
        }

        this.driverClass = getEnvOrProp("DB_DRIVER", props, "db.driver", "com.mysql.cj.jdbc.Driver");
        this.url = getEnvOrProp("DB_URL", props, "db.url", "jdbc:mysql://localhost:3306/caesar_chat_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        this.username = getEnvOrProp("DB_USERNAME", props, "db.username", "root");
        this.password = getEnvOrProp("DB_PASSWORD", props, "db.password", "root");
        this.poolSize = Integer.parseInt(getEnvOrProp("DB_POOL_SIZE", props, "db.pool.size", String.valueOf(DEFAULT_POOL_SIZE)));

        initPool(this.url, this.username, this.password, this.driverClass, this.poolSize);
    }

    private File resolveExternalConfigFile() {
        String configuredPath = System.getProperty("db.config");
        if (configuredPath == null || configuredPath.isBlank()) {
            configuredPath = System.getenv("DB_CONFIG_PATH");
        }
        if (configuredPath != null && !configuredPath.isBlank()) {
            File f = new File(configuredPath.trim());
            if (f.exists() && f.isFile()) {
                return f;
            }
        }

        File cwdConfig = new File("db.properties");
        if (cwdConfig.exists() && cwdConfig.isFile()) {
            return cwdConfig;
        }

        try {
            File codeSource = new File(DatabaseManager.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            File baseDir = codeSource.isFile() ? codeSource.getParentFile() : codeSource;
            if (baseDir != null) {
                File jarDirConfig = new File(baseDir, "db.properties");
                if (jarDirConfig.exists() && jarDirConfig.isFile()) {
                    return jarDirConfig;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String getEnvOrProp(String envKey, Properties props, String propKey, String defaultValue) {
        String envVal = System.getenv(envKey);
        if (envVal != null && !envVal.isBlank()) {
            return envVal.trim();
        }
        return props.getProperty(propKey, defaultValue);
    }

    
    public synchronized void initPool(String url, String username, String password, String driverClass, int poolSize) {
        if (initialized) {
            closePool();
        }

        this.url = url;
        this.username = username;
        this.password = password;
        this.driverClass = driverClass;
        this.poolSize = poolSize > 0 ? poolSize : DEFAULT_POOL_SIZE;
        this.connectionPool = new ArrayBlockingQueue<>(this.poolSize);
        this.createdConnections.set(0);

        try {
            Class.forName(this.driverClass);
        } catch (ClassNotFoundException e) {
            logger.error("JDBC Driver class not found: {}", this.driverClass, e);
            throw new RuntimeException("Failed to load JDBC Driver: " + this.driverClass, e);
        }

        logger.info("Initializing Database Connection Pool (size={}) to URL: {}", this.poolSize, this.url);

        for (int i = 0; i < this.poolSize; i++) {
            try {
                Connection conn = createNewConnection();
                if (connectionPool.offer(conn)) {
                    createdConnections.incrementAndGet();
                }
            } catch (SQLException e) {
                logger.error("Error creating connection {}/{}", i + 1, this.poolSize, e);
            }
        }

        this.initialized = true;
        if (connectionPool.isEmpty()) {
            logger.error("WARNING: Connection Pool initialized with 0 valid connections to {}. Check MySQL / db.properties!", this.url);
        } else {
            logger.info("Connection Pool initialized with {} ready connections.", connectionPool.size());
        }
    }

    
    private Connection createNewConnection() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    
    public Connection getConnection() throws SQLException, InterruptedException {
        if (!initialized) {
            synchronized (this) {
                if (!initialized) {
                    initPool();
                }
            }
        }

        
        Connection conn;
        if (createdConnections.get() == 0) {
            conn = createNewConnection();
            createdConnections.incrementAndGet();
            return conn;
        }

        conn = connectionPool.poll(BORROW_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (conn == null) {
            throw new SQLException("Hết thời gian chờ lấy kết nối từ Connection Pool (" + BORROW_TIMEOUT_SECONDS + "s)");
        }

        
        if (conn == null || conn.isClosed() || !conn.isValid(2)) {
            logger.warn("Borrowed connection is invalid/closed. Creating a replacement connection...");
            if (conn != null && !conn.isClosed()) {
                try {
                    conn.close();
                } catch (SQLException ignored) {
                }
            }
            conn = createNewConnection();
        }

        return conn;
    }

    
    public void releaseConnection(Connection conn) {
        if (conn == null) {
            return;
        }

        try {
            if (conn.isClosed() || !conn.isValid(2)) {
                logger.warn("Returned connection is broken/closed. Creating a replacement connection for the pool...");
                Connection newConn = createNewConnection();
                connectionPool.offer(newConn);
            } else {
                
                if (!conn.getAutoCommit()) {
                    conn.setAutoCommit(true);
                }
                boolean offered = connectionPool.offer(conn);
                if (!offered) {
                    logger.warn("Connection pool is full; closing excess returned connection.");
                    conn.close();
                }
            }
        } catch (SQLException e) {
            logger.error("Error releasing connection back to pool", e);
            try {
                conn.close();
            } catch (SQLException ignored) {
            }
        }
    }

    
    public synchronized void closePool() {
        logger.info("Closing all connections in Database Pool...");
        Connection conn;
        while ((conn = connectionPool.poll()) != null) {
            try {
                if (!conn.isClosed()) {
                    conn.close();
                }
            } catch (SQLException e) {
                logger.error("Error closing pooled connection", e);
            }
        }
        this.initialized = false;
        this.createdConnections.set(0);
        logger.info("Database Connection Pool closed.");
    }

    
    public int getAvailableConnections() {
        return connectionPool.size();
    }

    
    public int getPoolSize() {
        return poolSize;
    }

    
    public boolean isInitialized() {
        return initialized;
    }
}
