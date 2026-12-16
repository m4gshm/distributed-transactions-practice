package io.github.m4gshm.idempotent.consumer;

import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static io.github.m4gshm.idempotent.consumer.PartitionType.CURRENT;
import static io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages.INPUT_MESSAGES;
import static org.junit.jupiter.api.Assertions.*;

class MessageStorageIntegrationTest {

    private static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("test_db")
            .withUsername("tu")
            .withPassword("tp");

    private static DSLContext dslCtx;
    private static MessageStorage storage;
    private static String jdbcUrl;
    private static String dbUser;
    private static String dbPass;

    @BeforeAll
    static void setUp() throws Exception {
        PG.start();
        jdbcUrl = PG.getJdbcUrl();
        dbUser = PG.getUsername();
        dbPass = PG.getPassword();

        // DataSource — simple DriverManager delegate
        var ds = new DelegatingDataSource(jdbcUrl, dbUser, dbPass);

        dslCtx = DSL.using(ds, org.jooq.SQLDialect.POSTGRES);

        // Maintenance service — manual init (skip PostConstruct)
        var maintSvc = new MessageStorageMaintenanceServiceImpl(
                dslCtx,
                new org.springframework.transaction.support.TransactionTemplate(
                        new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds)),
                INPUT_MESSAGES,
                "yyyy_MM_dd",
                Clock.systemUTC(),
                false,
                false
        );

        // Create partitioned table (raw SQL — jOOQ createTable doesn't support PARTITION BY)
        try (Connection c = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            try (Statement s = c.createStatement()) {
                s.executeUpdate(
                        "CREATE TABLE IF NOT EXISTS input_messages (\n" +
                        "    id TEXT NOT NULL,\n" +
                        "    subscriber_id TEXT NOT NULL,\n" +
                        "    partition_id DATE NOT NULL,\n" +
                        "    event_timestamp TIMESTAMP NOT NULL,\n" +
                        "    created_at TIMESTAMP NOT NULL,\n" +
                        "    PRIMARY KEY (partition_id, subscriber_id, id)\n" +
                        ") PARTITION BY RANGE (partition_id)"
                );
            }
        }

        // Create partition
        maintSvc.addPartition(CURRENT, OffsetDateTime.now());

        // Storage with createPartitionOnStore=true
        storage = new MessageStorageImpl(maintSvc, dslCtx, INPUT_MESSAGES, Clock.systemUTC(), true);
    }

    @AfterAll
    static void tearDown() {
        PG.stop();
    }

    // Clear table between tests
    @BeforeEach
    void clearTable() throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            try (Statement s = c.createStatement()) {
                s.executeUpdate("DELETE FROM input_messages");
            }
        }
    }

    // === helpers ===

    private static Message makeMsg(String id, String sub) {
        return MessageImpl.builder()
                .messageID(id)
                .subscriberID(sub)
                .timestamp(OffsetDateTime.now())
                .build();
    }

    private static int countAll() throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            try (Statement s = c.createStatement()) {
                try (var rs = s.executeQuery("SELECT COUNT(*) FROM input_messages")) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        }
    }

    private static int countById(String id) throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            try (Statement s = c.createStatement()) {
                var escaped = id.replace("'", "''");
                try (var rs = s.executeQuery("SELECT COUNT(*) FROM input_messages WHERE id = '" + escaped + "'")) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        }
    }

    // === minimal DelegatingDataSource ===

    private static class DelegatingDataSource implements javax.sql.DataSource {
        private final String url, user, pass;

        DelegatingDataSource(String url, String user, String pass) {
            this.url = url; this.user = user; this.pass = pass;
        }

        @Override public Connection getConnection() {
            try { return DriverManager.getConnection(url, user, pass); }
            catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        }
        @Override public Connection getConnection(String u, String p) {
            try { return DriverManager.getConnection(url, u, p); }
            catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        }
        @Override public <T> T unwrap(java.lang.Class<T> iface) { return null; }
        @Override public boolean isWrapperFor(java.lang.Class<?> iface) { return false; }
        @Override public java.util.logging.Logger getParentLogger() { return null; }
        @Override public java.io.PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(java.io.PrintWriter pw) {}
        @Override public void setLoginTimeout(int secs) {}
        @Override public int getLoginTimeout() { return 0; }
    }

    // --- Tests ---

    @Test
    void storeUnique_insertsNewMessage() throws Exception {
        var id = "msg-" + UUID.randomUUID();
        var msg = makeMsg(id, "sub-001");
        assertDoesNotThrow(() -> storage.storeUnique(msg));
        assertEquals(1, countById(id));
    }

    @Test
    void storeUnique_duplicateThrows() throws Exception {
        var msg = makeMsg("dup-msg", "sub-dup");
        storage.storeUnique(msg);
        assertThrows(MessageAlreadyProcessedException.class, () -> storage.storeUnique(msg));
    }

    @Test
    void storeUnique_sameIdDifferentSubscribers_succeeds() throws Exception {
        var ts = OffsetDateTime.now();
        var msg1 = MessageImpl.builder().messageID("same-id").subscriberID("sa").timestamp(ts).build();
        var msg2 = MessageImpl.builder().messageID("same-id").subscriberID("sb").timestamp(ts).build();

        assertDoesNotThrow(() -> storage.storeUnique(msg1));
        assertDoesNotThrow(() -> storage.storeUnique(msg2));

        assertEquals(2, countById("same-id"));
    }

    @Test
    void storeUnique_multipleDistinctMessages() throws Exception {
        var ts = OffsetDateTime.now();
        var msgs = List.of(
                MessageImpl.builder().messageID("m1").subscriberID("x").timestamp(ts).build(),
                MessageImpl.builder().messageID("m2").subscriberID("y").timestamp(ts).build(),
                MessageImpl.builder().messageID("m3").subscriberID("z").timestamp(ts).build()
        );
        msgs.forEach(storage::storeUnique);
        assertEquals(3, countAll());
    }
}