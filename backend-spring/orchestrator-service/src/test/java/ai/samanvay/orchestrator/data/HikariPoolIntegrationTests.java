package ai.samanvay.orchestrator.data;

import ai.samanvay.orchestrator.auth.CitizenJwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * PR-1.2 (PRA-001) PostgreSQL integration tests verifying HikariCP connection pooling:
 * - Bounded pool configuration & initialization
 * - Physical connection reuse
 * - Concurrent access without exceeding maxPoolSize
 * - Bounded acquisition timeout (no raw DriverManager fallback)
 * - Recovery after pool exhaustion
 * - Graceful shutdown
 * - Transaction rollback integrity on pooled connections
 */
class HikariPoolIntegrationTests {

    private String url;
    private String user;
    private String pass;
    private final List<SamanvayDatabaseService> toClose = new ArrayList<>();

    @BeforeEach
    void setUp() {
        url = System.getenv().getOrDefault("QA_DB_URL", "");
        user = System.getenv().getOrDefault("QA_DB_USER", "postgres");
        pass = System.getenv().getOrDefault("QA_DB_PASSWORD", "");
        boolean requireIt = "true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"));

        if (url.isBlank()) {
            if (requireIt) fail("REQUIRE_POSTGRES_IT=true but QA_DB_URL is not configured.");
            assumeTrue(false, "QA_DB_URL not set; skipping PostgreSQL HikariCP integration test.");
        }
    }

    @AfterEach
    void tearDown() {
        for (SamanvayDatabaseService db : toClose) {
            db.close();
        }
        toClose.clear();
    }

    private SamanvayDatabaseService newPool(int maxPoolSize, int minIdle, long connTimeoutMs) {
        ObjectMapper mapper = new ObjectMapper();
        CitizenJwtService jwt = new CitizenJwtService(
                "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==",
                "samanvay-ai", 900L, 604800L, false, mapper);
        SamanvayDatabaseService db = new SamanvayDatabaseService(
                url, user, pass, "", "", "", "", "", jwt, mapper,
                maxPoolSize, minIdle, connTimeoutMs, Math.min(connTimeoutMs, 2000L), 60_000L, 300_000L, 10_000L);
        toClose.add(db);
        return db;
    }

    @Test
    void reusesPhysicalConnectionsAndReportsBoundedStats() throws Exception {
        SamanvayDatabaseService db = newPool(3, 1, 5000L);
        db.init();

        int pid1;
        int pid2;
        try (Connection c1 = db.openConnection()) {
            pid1 = queryBackendPid(c1);
        }
        try (Connection c2 = db.openConnection()) {
            pid2 = queryBackendPid(c2);
        }

        assertEquals(pid1, pid2, "Sequential borrow/return must reuse pooled physical connection");
        SamanvayDatabaseService.PoolStats stats = db.getPoolStats();
        assertEquals(3, stats.maxPoolSize());
        assertEquals(0, stats.activeConnections());
        assertTrue(stats.totalConnections() <= 3);
    }

    @Test
    void concurrentQueriesRespectMaxPoolSizeAndReturnCleanly() throws Exception {
        SamanvayDatabaseService db = newPool(4, 1, 10_000L);
        db.init();

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Integer>> futures = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try (Connection conn = db.openConnection();
                     PreparedStatement ps = conn.prepareStatement("SELECT pg_sleep(0.05), 1");
                     ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertTrue(db.getPoolStats().totalConnections() <= 4);
                    return rs.getInt(2);
                }
            }));
        }
        start.countDown();
        for (Future<Integer> f : futures) {
            assertEquals(1, f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertEquals(0, db.getPoolStats().activeConnections());
        assertTrue(db.getPoolStats().totalConnections() <= 4);
    }

    @Test
    void acquisitionTimeoutFailsLoudlyAndRecoversAfterRelease() throws Exception {
        SamanvayDatabaseService db = newPool(2, 1, 350L);
        try (Connection c1 = db.openConnection(); Connection c2 = db.openConnection()) {
            assertEquals(2, db.getPoolStats().activeConnections());
            // 3rd acquisition MUST time out with SQLException (no raw DriverManager fallback!)
            long t0 = System.currentTimeMillis();
            assertThrows(SQLException.class, db::openConnection);
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(elapsed >= 250, "Expected bounded HikariCP timeout wait, got " + elapsed + "ms");
        }
        // After releasing c1 and c2, pool recovers immediately
        try (Connection c3 = db.openConnection()) {
            assertTrue(queryBackendPid(c3) > 0);
        }
        assertEquals(0, db.getPoolStats().activeConnections());
    }

    @Test
    void gracefulShutdownClosesPoolAndRejectsNewBorrows() throws Exception {
        SamanvayDatabaseService db = newPool(2, 1, 2000L);
        try (Connection conn = db.openConnection()) {
            assertTrue(queryBackendPid(conn) > 0);
        }
        assertFalse(db.isPoolClosed());
        db.close();
        assertTrue(db.isPoolClosed());
        // Repeated close() must be safe and idempotent
        assertDoesNotThrow(db::close);
        assertEquals(0, db.getPoolStats().totalConnections());
        // Borrowing after close() MUST throw SQLException and never resurrect a new pool
        assertThrows(SQLException.class, db::openConnection);
        assertTrue(db.isPoolClosed());
    }

    @Test
    void transactionRollbackWorksCleanlyOnPooledConnection() throws Exception {
        SamanvayDatabaseService db = newPool(2, 1, 5000L);
        db.init();

        String syntheticId = "CIT-POOL-TX-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, 'Pool Test', 'x', '', 'ACTIVE', 'BCRYPT')")) {
                ps.setString(1, syntheticId);
                ps.setString(2, syntheticId.toLowerCase() + "@t.local");
                ps.executeUpdate();
            }
            conn.rollback();
            conn.setAutoCommit(true);
        }

        // Verify rolled-back row is not visible on a subsequent pooled connection
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM user_accounts WHERE citizen_id = ?")) {
            ps.setString(1, syntheticId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    private int queryBackendPid(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT pg_backend_pid()");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }
}
