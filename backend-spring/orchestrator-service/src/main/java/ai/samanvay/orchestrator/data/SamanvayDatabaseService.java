package ai.samanvay.orchestrator.data;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.security.AccountStatus;
import ai.samanvay.common.security.Role;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * PostgreSQL persistence layer storing users, roles, refresh tokens (hashed only),
 * security audit logs, citizen profiles, and workflow states.
 * Configured via DB_URL / DB_USERNAME / DB_PASSWORD.
 */
@Service
public class SamanvayDatabaseService {

    private static final Logger log = LoggerFactory.getLogger(SamanvayDatabaseService.class);

    public record UserAccountRecord(
            String id,
            String email,
            String phone,
            String fullName,
            String passwordHash,
            String legacySalt,
            String passwordAlgo,
            AccountStatus accountStatus,
            int failedLoginAttempts,
            Instant lockedUntil,
            Set<String> roles,
            String createdAt,
            String updatedAt
    ) {}

    public record RefreshTokenRecord(
            String id,
            String userId,
            String tokenHash,
            Instant expiresAt,
            Instant revokedAt,
            String replacedByTokenId,
            Instant createdAt
    ) {}

    public record PoolStats(
            int activeConnections,
            int idleConnections,
            int totalConnections,
            int threadsAwaitingConnection,
            int maxPoolSize
    ) {}

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final String demoCitizenPassword;
    private final String adminEmail;
    private final String adminPassword;
    private final String operatorEmail;
    private final String operatorPassword;
    private final CitizenJwtService jwtService;
    private final ObjectMapper objectMapper;

    private final int maxPoolSize;
    private final int minIdle;
    private final long connectionTimeoutMs;
    private final long validationTimeoutMs;
    private final long idleTimeoutMs;
    private final long maxLifetimeMs;
    private final long leakDetectionThresholdMs;

    private volatile HikariDataSource dataSource;
    private volatile boolean closed = false;
    private final Object poolLock = new Object();

    @Autowired
    public SamanvayDatabaseService(
            @Value("${samanvay.db.url:jdbc:postgresql://localhost:5432/samanvay}") String jdbcUrl,
            @Value("${samanvay.db.username:postgres}") String username,
            @Value("${samanvay.db.password:${PGPASSWORD:postgres}}") String password,
            @Value("${samanvay.seed.demo-citizen-password:${DEMO_CITIZEN_PASSWORD:}}") String demoCitizenPassword,
            @Value("${samanvay.seed.admin-email:${ADMIN_EMAIL:}}") String adminEmail,
            @Value("${samanvay.seed.admin-password:${ADMIN_PASSWORD:}}") String adminPassword,
            @Value("${samanvay.seed.operator-email:${OPERATOR_EMAIL:}}") String operatorEmail,
            @Value("${samanvay.seed.operator-password:${OPERATOR_PASSWORD:}}") String operatorPassword,
            CitizenJwtService jwtService,
            ObjectMapper objectMapper,
            @Value("${samanvay.db.pool.maximum-pool-size:20}") int maxPoolSize,
            @Value("${samanvay.db.pool.minimum-idle:4}") int minIdle,
            @Value("${samanvay.db.pool.connection-timeout-ms:10000}") long connectionTimeoutMs,
            @Value("${samanvay.db.pool.validation-timeout-ms:5000}") long validationTimeoutMs,
            @Value("${samanvay.db.pool.idle-timeout-ms:300000}") long idleTimeoutMs,
            @Value("${samanvay.db.pool.max-lifetime-ms:1800000}") long maxLifetimeMs,
            @Value("${samanvay.db.pool.leak-detection-threshold-ms:30000}") long leakDetectionThresholdMs) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.demoCitizenPassword = demoCitizenPassword != null ? demoCitizenPassword : "";
        this.adminEmail = adminEmail != null ? adminEmail.trim().toLowerCase() : "";
        this.adminPassword = adminPassword != null ? adminPassword : "";
        this.operatorEmail = operatorEmail != null ? operatorEmail.trim().toLowerCase() : "";
        this.operatorPassword = operatorPassword != null ? operatorPassword : "";
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
        this.maxPoolSize = Math.max(1, maxPoolSize);
        this.minIdle = Math.max(0, Math.min(this.maxPoolSize, minIdle));
        this.connectionTimeoutMs = Math.max(250L, connectionTimeoutMs);
        this.validationTimeoutMs = Math.max(250L, Math.min(this.connectionTimeoutMs, validationTimeoutMs));
        this.idleTimeoutMs = Math.max(10_000L, idleTimeoutMs);
        this.maxLifetimeMs = Math.max(30_000L, maxLifetimeMs);
        this.leakDetectionThresholdMs = Math.max(0L, leakDetectionThresholdMs);
    }

    /** Backwards-compatible constructor preserving existing 10-arg callers/tests with bounded defaults. */
    public SamanvayDatabaseService(
            String jdbcUrl,
            String username,
            String password,
            String demoCitizenPassword,
            String adminEmail,
            String adminPassword,
            String operatorEmail,
            String operatorPassword,
            CitizenJwtService jwtService,
            ObjectMapper objectMapper) {
        this(jdbcUrl, username, password, demoCitizenPassword, adminEmail, adminPassword,
                operatorEmail, operatorPassword, jwtService, objectMapper,
                10, 1, 10_000L, 5_000L, 300_000L, 1_800_000L, 30_000L);
    }

    @PostConstruct
    public void init() {
        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("PostgreSQL JDBC driver not found", e);
        }

        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS user_profiles (
                        citizen_id   VARCHAR(128) PRIMARY KEY,
                        name         VARCHAR(255),
                        dob          VARCHAR(64),
                        gender       VARCHAR(64),
                        state        VARCHAR(128),
                        city         VARCHAR(128),
                        pincode      VARCHAR(32),
                        mobile       VARCHAR(64),
                        email        VARCHAR(255),
                        address      TEXT,
                        verified     BOOLEAN DEFAULT TRUE,
                        profile_json TEXT,
                        updated_at   VARCHAR(64)
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS workflow_states (
                        request_id     VARCHAR(128) PRIMARY KEY,
                        citizen_id     VARCHAR(128),
                        status         VARCHAR(64),
                        intent         VARCHAR(128),
                        query_text     TEXT,
                        approval_state VARCHAR(64),
                        duration_ms    BIGINT DEFAULT 0,
                        state_json     TEXT,
                        created_at     VARCHAR(64),
                        updated_at     VARCHAR(64)
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS user_accounts (
                        citizen_id            VARCHAR(128) PRIMARY KEY,
                        email                 VARCHAR(255) UNIQUE NOT NULL,
                        name                  VARCHAR(255),
                        password_hash         VARCHAR(255) NOT NULL,
                        salt                  VARCHAR(128) NOT NULL DEFAULT '',
                        created_at            VARCHAR(64),
                        updated_at            VARCHAR(64)
                    )
                    """);

            // Idempotent Module 1 schema migrations
            stmt.execute("ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS phone VARCHAR(32)");
            stmt.execute("ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS account_status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE'");
            stmt.execute("ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS failed_login_attempts INT NOT NULL DEFAULT 0");
            stmt.execute("ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS locked_until TIMESTAMP WITH TIME ZONE");
            stmt.execute("ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS password_algo VARCHAR(32) NOT NULL DEFAULT 'BCRYPT'");

            stmt.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_user_accounts_email_lower ON user_accounts (LOWER(email))");
            stmt.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_user_accounts_phone_unique ON user_accounts (phone) WHERE phone IS NOT NULL AND phone <> ''");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS roles (
                        id   SERIAL PRIMARY KEY,
                        name VARCHAR(32) UNIQUE NOT NULL
                    )
                    """);
            stmt.execute("INSERT INTO roles (name) VALUES ('CITIZEN'), ('OPERATOR'), ('ADMIN') ON CONFLICT (name) DO NOTHING");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS user_roles (
                        user_id VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
                        role_id INT NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
                        PRIMARY KEY (user_id, role_id)
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS refresh_tokens (
                        id                   VARCHAR(64) PRIMARY KEY,
                        user_id              VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
                        token_hash           VARCHAR(128) UNIQUE NOT NULL,
                        expires_at           TIMESTAMP WITH TIME ZONE NOT NULL,
                        revoked_at           TIMESTAMP WITH TIME ZONE,
                        replaced_by_token_id VARCHAR(64),
                        created_at           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user ON refresh_tokens (user_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_refresh_tokens_hash ON refresh_tokens (token_hash)");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS audit_logs (
                        id            VARCHAR(64) PRIMARY KEY,
                        actor_id      VARCHAR(128),
                        action        VARCHAR(64) NOT NULL,
                        resource_type VARCHAR(64),
                        resource_id   VARCHAR(128),
                        timestamp     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                        outcome       VARCHAR(32) NOT NULL,
                        safe_metadata TEXT
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_audit_logs_actor ON audit_logs (actor_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_audit_logs_timestamp ON audit_logs (timestamp DESC)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_workflow_citizen ON workflow_states (citizen_id)");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize PostgreSQL database (" + jdbcUrl + "): " + e.getMessage(), e);
        }

        // Execute Module 2, 3, Phase 7.1 & Phase 7.3 idempotent migrations from classpath SQL (single source of truth)
        runSqlMigration("db/migration/V2__domain_data_architecture.sql");
        runSqlMigration("db/migration/V3__operator_assignments_and_address_primary.sql");
        runSqlMigration("db/migration/V4__notifications.sql");
        runSqlMigration("db/migration/V5__workflow_bridge_idempotency.sql");
        runSqlMigration("db/migration/V6__secure_document_vault.sql");
        runSqlMigration("db/migration/V7__sla_policies.sql");
        runSqlMigration("db/migration/V8__sse_event_cursor_indexes.sql");

        // Ensure every existing account has at least the CITIZEN role
        backfillCitizenRoles();

        // Seed demo citizen profile and optional env-configured accounts
        seedAccounts();
    }

    private void runSqlMigration(String resourcePath) {
        try (var is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException("Migration script not found on classpath: " + resourcePath);
            }
            String sql = new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
                for (String raw : sql.split(";")) {
                    String cleaned = raw.lines()
                            .map(String::trim)
                            .filter(l -> !l.startsWith("--") && !l.isEmpty())
                            .collect(java.util.stream.Collectors.joining("\n"));
                    if (!cleaned.isBlank()) {
                        stmt.execute(cleaned);
                    }
                }
            }
            log.info("Applied idempotent SQL migration: {}", resourcePath);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to apply migration " + resourcePath + ": " + e.getMessage(), e);
        }
    }

    public Connection openConnection() throws SQLException {
        return getConnection();
    }

    private void backfillCitizenRoles() {
        String sql = """
                INSERT INTO user_roles (user_id, role_id)
                SELECT ua.citizen_id, r.id
                FROM user_accounts ua
                CROSS JOIN roles r
                WHERE r.name = 'CITIZEN'
                  AND NOT EXISTS (SELECT 1 FROM user_roles ur WHERE ur.user_id = ua.citizen_id)
                ON CONFLICT DO NOTHING
                """;
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            log.warn("Role backfill skipped: {}", e.getMessage());
        }
    }

    private void seedAccounts() {
        if (listProfiles().isEmpty()) {
            saveProfile(CitizenProfile.defaultDemoCitizen());
        }

        CitizenProfile def = CitizenProfile.defaultDemoCitizen();
        if (!demoCitizenPassword.isBlank() && findAccountByEmail(def.getEmail()) == null) {
            String hash = jwtService.hashPassword(demoCitizenPassword);
            saveAccount(def.getId(), def.getEmail().toLowerCase(), null, def.getName(), hash, "", "BCRYPT", Set.of(Role.CITIZEN.name()));
            log.info("Seeded demo citizen account from DEMO_CITIZEN_PASSWORD.");
        }

        if (!adminEmail.isBlank() && !adminPassword.isBlank() && findAccountByEmail(adminEmail) == null) {
            String adminId = "ADM-2026-0001";
            String hash = jwtService.hashPassword(adminPassword);
            saveAccount(adminId, adminEmail, null, "System Administrator", hash, "", "BCRYPT", Set.of(Role.ADMIN.name()));
            log.info("Seeded ADMIN account from ADMIN_EMAIL/ADMIN_PASSWORD environment variables.");
        }

        if (!operatorEmail.isBlank() && !operatorPassword.isBlank() && findAccountByEmail(operatorEmail) == null) {
            String opId = "OPR-2026-0001";
            String hash = jwtService.hashPassword(operatorPassword);
            saveAccount(opId, operatorEmail, null, "Operations Officer", hash, "", "BCRYPT", Set.of(Role.OPERATOR.name()));
            log.info("Seeded OPERATOR account from OPERATOR_EMAIL/OPERATOR_PASSWORD environment variables.");
        }
    }

    private HikariDataSource ensureDataSource() throws SQLException {
        if (this.closed) {
            throw new SQLException("Database connection pool has been shut down.");
        }
        HikariDataSource ds = this.dataSource;
        if (ds != null && !ds.isClosed()) {
            return ds;
        }
        synchronized (poolLock) {
            if (this.closed) {
                throw new SQLException("Database connection pool has been shut down.");
            }
            ds = this.dataSource;
            if (ds != null && !ds.isClosed()) {
                return ds;
            }
            HikariConfig config = new HikariConfig();
            config.setPoolName("samanvay-orchestrator-pool");
            config.setJdbcUrl(jdbcUrl);
            config.setUsername(username);
            config.setPassword(password);
            config.setDriverClassName("org.postgresql.Driver");
            config.setMaximumPoolSize(maxPoolSize);
            config.setMinimumIdle(minIdle);
            config.setConnectionTimeout(connectionTimeoutMs);
            config.setValidationTimeout(validationTimeoutMs);
            config.setIdleTimeout(idleTimeoutMs);
            config.setMaxLifetime(maxLifetimeMs);
            if (leakDetectionThresholdMs > 0) {
                config.setLeakDetectionThreshold(leakDetectionThresholdMs);
            }
            config.setRegisterMbeans(false);
            config.setAutoCommit(true);
            HikariDataSource created = new HikariDataSource(config);
            this.dataSource = created;
            log.info("Initialized HikariCP pool '{}' (maxPoolSize={}, minIdle={}, connTimeoutMs={}, validationTimeoutMs={}, idleTimeoutMs={}, maxLifetimeMs={})",
                    created.getPoolName(), maxPoolSize, minIdle, connectionTimeoutMs, validationTimeoutMs, idleTimeoutMs, maxLifetimeMs);
            return created;
        }
    }

    public PoolStats getPoolStats() {
        HikariDataSource ds = this.dataSource;
        if (ds == null || ds.isClosed()) {
            return new PoolStats(0, 0, 0, 0, maxPoolSize);
        }
        HikariPoolMXBean mx = ds.getHikariPoolMXBean();
        if (mx == null) {
            return new PoolStats(0, 0, 0, 0, maxPoolSize);
        }
        return new PoolStats(
                mx.getActiveConnections(),
                mx.getIdleConnections(),
                mx.getTotalConnections(),
                mx.getThreadsAwaitingConnection(),
                maxPoolSize
        );
    }

    public boolean isPoolClosed() {
        HikariDataSource ds = this.dataSource;
        return ds == null || ds.isClosed();
    }

    @PreDestroy
    public void close() {
        synchronized (poolLock) {
            this.closed = true;
            HikariDataSource ds = this.dataSource;
            if (ds != null && !ds.isClosed()) {
                ds.close();
                log.info("Closed HikariCP pool '{}'.", ds.getPoolName());
            }
        }
    }

    private Connection getConnection() throws SQLException {
        return ensureDataSource().getConnection();
    }

    // ==================== USER ACCOUNTS & ROLES ====================

    public synchronized void saveAccount(String userId, String email, String phone, String fullName,
                                         String passwordHash, String legacySalt, String passwordAlgo,
                                         Set<String> roles) {
        String now = IdGenerator.nowIso();
        String normalizedPhone = (phone == null || phone.isBlank()) ? null : phone.trim();
        String sql = """
                INSERT INTO user_accounts (
                    citizen_id, email, phone, name, password_hash, salt, password_algo, account_status, failed_login_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 0, ?, ?)
                ON CONFLICT (citizen_id) DO UPDATE SET
                    email = EXCLUDED.email,
                    phone = COALESCE(EXCLUDED.phone, user_accounts.phone),
                    name = EXCLUDED.name,
                    password_hash = EXCLUDED.password_hash,
                    salt = EXCLUDED.salt,
                    password_algo = EXCLUDED.password_algo,
                    updated_at = EXCLUDED.updated_at
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, email.toLowerCase());
            ps.setString(3, normalizedPhone);
            ps.setString(4, fullName);
            ps.setString(5, passwordHash);
            ps.setString(6, legacySalt != null ? legacySalt : "");
            ps.setString(7, passwordAlgo != null ? passwordAlgo : "BCRYPT");
            ps.setString(8, now);
            ps.setString(9, now);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save user account: " + e.getMessage(), e);
        }
        if (roles != null && !roles.isEmpty()) {
            setUserRoles(userId, roles);
        }
    }

    public UserAccountRecord findAccountByEmail(String email) {
        if (email == null || email.isBlank()) return null;
        String sql = """
                SELECT citizen_id, email, phone, name, password_hash, salt, password_algo,
                       account_status, failed_login_attempts, locked_until, created_at, updated_at
                FROM user_accounts WHERE LOWER(email) = LOWER(?)
                """;
        return querySingleAccount(sql, email.trim());
    }

    public UserAccountRecord findAccountByPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String sql = """
                SELECT citizen_id, email, phone, name, password_hash, salt, password_algo,
                       account_status, failed_login_attempts, locked_until, created_at, updated_at
                FROM user_accounts WHERE phone = ?
                """;
        return querySingleAccount(sql, phone.trim());
    }

    public UserAccountRecord findAccountByEmailOrPhone(String identifier) {
        if (identifier == null || identifier.isBlank()) return null;
        String trimmed = identifier.trim();
        if (trimmed.contains("@")) {
            return findAccountByEmail(trimmed);
        }
        UserAccountRecord byPhone = findAccountByPhone(trimmed);
        if (byPhone != null) return byPhone;
        return findAccountByEmail(trimmed);
    }

    public UserAccountRecord findAccountById(String userId) {
        if (userId == null || userId.isBlank()) return null;
        String sql = """
                SELECT citizen_id, email, phone, name, password_hash, salt, password_algo,
                       account_status, failed_login_attempts, locked_until, created_at, updated_at
                FROM user_accounts WHERE citizen_id = ?
                """;
        return querySingleAccount(sql, userId.trim());
    }

    public boolean phoneExists(String phone) {
        if (phone == null || phone.isBlank()) return false;
        return findAccountByPhone(phone) != null;
    }

    private UserAccountRecord querySingleAccount(String sql, String param) {
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String id = rs.getString("citizen_id");
                    Set<String> roles = getUserRoles(id);
                    Timestamp lockedTs = rs.getTimestamp("locked_until");
                    return new UserAccountRecord(
                            id,
                            rs.getString("email"),
                            rs.getString("phone"),
                            rs.getString("name"),
                            rs.getString("password_hash"),
                            rs.getString("salt"),
                            rs.getString("password_algo"),
                            AccountStatus.fromString(rs.getString("account_status")),
                            rs.getInt("failed_login_attempts"),
                            lockedTs != null ? lockedTs.toInstant() : null,
                            roles,
                            rs.getString("created_at"),
                            rs.getString("updated_at")
                    );
                }
                return null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to query user account: " + e.getMessage(), e);
        }
    }

    public List<UserAccountRecord> listAllAccounts() {
        List<UserAccountRecord> out = new ArrayList<>();
        String sql = """
                SELECT citizen_id, email, phone, name, password_hash, salt, password_algo,
                       account_status, failed_login_attempts, locked_until, created_at, updated_at
                FROM user_accounts ORDER BY created_at DESC NULLS LAST
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString("citizen_id");
                Timestamp lockedTs = rs.getTimestamp("locked_until");
                out.add(new UserAccountRecord(
                        id,
                        rs.getString("email"),
                        rs.getString("phone"),
                        rs.getString("name"),
                        "", // never expose password hash in lists
                        "",
                        rs.getString("password_algo"),
                        AccountStatus.fromString(rs.getString("account_status")),
                        rs.getInt("failed_login_attempts"),
                        lockedTs != null ? lockedTs.toInstant() : null,
                        getUserRoles(id),
                        rs.getString("created_at"),
                        rs.getString("updated_at")
                ));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list user accounts: " + e.getMessage(), e);
        }
        return out;
    }

    public Set<String> getUserRoles(String userId) {
        Set<String> roles = new LinkedHashSet<>();
        String sql = """
                SELECT r.name FROM user_roles ur
                JOIN roles r ON r.id = ur.role_id
                WHERE ur.user_id = ?
                ORDER BY r.name
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    roles.add(rs.getString("name"));
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to load roles for user: {}", e.getMessage());
        }
        if (roles.isEmpty()) {
            roles.add(Role.CITIZEN.name());
        }
        return roles;
    }

    public void setUserRoles(String userId, Set<String> roles) {
        if (userId == null || roles == null || roles.isEmpty()) return;
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Canonical lock order: lock user_accounts BEFORE modifying user_roles so role revocation
                // strictly serializes with OperatorTransactionalService (no TOCTOU race).
                try (PreparedStatement lock = conn.prepareStatement("SELECT citizen_id FROM user_accounts WHERE citizen_id = ? FOR UPDATE")) {
                    lock.setString(1, userId);
                    try (ResultSet rs = lock.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            throw new IllegalArgumentException("User account not found: " + userId);
                        }
                    }
                }
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM user_roles WHERE user_id = ?")) {
                    del.setString(1, userId);
                    del.executeUpdate();
                }
                String insertSql = "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ? ON CONFLICT DO NOTHING";
                try (PreparedStatement ins = conn.prepareStatement(insertSql)) {
                    for (String r : roles) {
                        Role parsed = Role.fromString(r);
                        if (parsed != null) {
                            ins.setString(1, userId);
                            ins.setString(2, parsed.name());
                            ins.addBatch();
                        }
                    }
                    ins.executeBatch();
                }
                conn.commit();
            } catch (RuntimeException | SQLException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw e;
            } finally {
                try { conn.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update user roles: " + e.getMessage(), e);
        }
    }

    public void updateAccountStatus(String userId, AccountStatus status) {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Canonical lock order: acquire FOR UPDATE on user_accounts so account disabling
                // strictly serializes with OperatorTransactionalService.
                try (PreparedStatement lock = conn.prepareStatement("SELECT citizen_id FROM user_accounts WHERE citizen_id = ? FOR UPDATE")) {
                    lock.setString(1, userId);
                    try (ResultSet rs = lock.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            throw new IllegalArgumentException("User account not found: " + userId);
                        }
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE user_accounts SET account_status = ?, updated_at = ? WHERE citizen_id = ?")) {
                    ps.setString(1, status.name());
                    ps.setString(2, IdGenerator.nowIso());
                    ps.setString(3, userId);
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (RuntimeException | SQLException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw e;
            } finally {
                try { conn.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update account status: " + e.getMessage(), e);
        }
    }

    public synchronized void upgradePasswordToBcrypt(String userId, String bcryptHash) {
        String sql = "UPDATE user_accounts SET password_hash = ?, salt = '', password_algo = 'BCRYPT', updated_at = ? WHERE citizen_id = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bcryptHash);
            ps.setString(2, IdGenerator.nowIso());
            ps.setString(3, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to upgrade password hash algorithm: {}", e.getMessage());
        }
    }

    public synchronized void recordLoginFailure(String userId, int maxAttempts, long lockoutMinutes) {
        String sql = """
                UPDATE user_accounts
                SET failed_login_attempts = failed_login_attempts + 1,
                    locked_until = CASE
                        WHEN failed_login_attempts + 1 >= ? THEN NOW() + (? || ' minutes')::INTERVAL
                        ELSE locked_until
                    END,
                    updated_at = ?
                WHERE citizen_id = ?
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, maxAttempts);
            ps.setString(2, String.valueOf(lockoutMinutes));
            ps.setString(3, IdGenerator.nowIso());
            ps.setString(4, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to record login failure: {}", e.getMessage());
        }
    }

    public synchronized void resetLoginFailures(String userId) {
        String sql = "UPDATE user_accounts SET failed_login_attempts = 0, locked_until = NULL, updated_at = ? WHERE citizen_id = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, IdGenerator.nowIso());
            ps.setString(2, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to reset login failures: {}", e.getMessage());
        }
    }

    // ==================== REFRESH TOKENS (HASHED ONLY) ====================

    public synchronized void storeRefreshToken(String tokenId, String userId, String tokenHash, Instant expiresAt) {
        String sql = "INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, ?, NOW())";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tokenId);
            ps.setString(2, userId);
            ps.setString(3, tokenHash);
            ps.setTimestamp(4, Timestamp.from(expiresAt));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to store refresh token: " + e.getMessage(), e);
        }
    }

    public RefreshTokenRecord findRefreshTokenByHash(String tokenHash) {
        String sql = "SELECT id, user_id, token_hash, expires_at, revoked_at, replaced_by_token_id, created_at FROM refresh_tokens WHERE token_hash = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tokenHash);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Timestamp revokedTs = rs.getTimestamp("revoked_at");
                    return new RefreshTokenRecord(
                            rs.getString("id"),
                            rs.getString("user_id"),
                            rs.getString("token_hash"),
                            rs.getTimestamp("expires_at").toInstant(),
                            revokedTs != null ? revokedTs.toInstant() : null,
                            rs.getString("replaced_by_token_id"),
                            rs.getTimestamp("created_at").toInstant()
                    );
                }
                return null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to lookup refresh token: " + e.getMessage(), e);
        }
    }

    public synchronized void revokeRefreshToken(String tokenId, String replacedByTokenId) {
        String sql = "UPDATE refresh_tokens SET revoked_at = NOW(), replaced_by_token_id = COALESCE(?, replaced_by_token_id) WHERE id = ? AND revoked_at IS NULL";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, replacedByTokenId);
            ps.setString(2, tokenId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to revoke refresh token: {}", e.getMessage());
        }
    }

    public synchronized int revokeAllUserRefreshTokens(String userId) {
        String sql = "UPDATE refresh_tokens SET revoked_at = NOW() WHERE user_id = ? AND revoked_at IS NULL";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            return ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to revoke all refresh tokens for user: {}", e.getMessage());
            return 0;
        }
    }

    // ==================== SECURITY AUDIT LOGS ====================

    public synchronized void writeAuditLog(String actorId, String action, String resourceType,
                                           String resourceId, String outcome, Map<String, Object> safeMetadata) {
        String id = "AUD-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        String sql = """
                INSERT INTO audit_logs (id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata)
                VALUES (?, ?, ?, ?, ?, NOW(), ?, ?)
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, actorId);
            ps.setString(3, action);
            ps.setString(4, resourceType);
            ps.setString(5, resourceId);
            ps.setString(6, outcome);
            ps.setString(7, safeMetadata != null ? toJson(safeMetadata) : "{}");
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to write audit log: {}", e.getMessage());
        }
    }

    public List<Map<String, Object>> listAuditLogs(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        String sql = "SELECT id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata FROM audit_logs ORDER BY timestamp DESC LIMIT ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, Math.min(limit, 500)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", rs.getString("id"));
                    row.put("actorId", rs.getString("actor_id"));
                    row.put("action", rs.getString("action"));
                    row.put("resourceType", rs.getString("resource_type"));
                    row.put("resourceId", rs.getString("resource_id"));
                    Timestamp ts = rs.getTimestamp("timestamp");
                    row.put("timestamp", ts != null ? ts.toInstant().toString() : null);
                    row.put("outcome", rs.getString("outcome"));
                    row.put("safeMetadata", rs.getString("safe_metadata"));
                    out.add(row);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list audit logs: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== USER PROFILES ====================

    public synchronized CitizenProfile saveProfile(CitizenProfile profile) {
        if (profile == null || profile.getId() == null || profile.getId().isBlank()) {
            throw new IllegalArgumentException("citizen id is required");
        }
        String now = IdGenerator.nowIso();
        String json = toJson(profile);
        String sql = """
                INSERT INTO user_profiles (
                    citizen_id, name, dob, gender, state, city, pincode, mobile, email, address, verified, profile_json, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (citizen_id) DO UPDATE SET
                    name = EXCLUDED.name,
                    dob = EXCLUDED.dob,
                    gender = EXCLUDED.gender,
                    state = EXCLUDED.state,
                    city = EXCLUDED.city,
                    pincode = EXCLUDED.pincode,
                    mobile = EXCLUDED.mobile,
                    email = EXCLUDED.email,
                    address = EXCLUDED.address,
                    verified = EXCLUDED.verified,
                    profile_json = EXCLUDED.profile_json,
                    updated_at = EXCLUDED.updated_at
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, profile.getId());
            ps.setString(2, profile.getName());
            ps.setString(3, profile.getDob());
            ps.setString(4, profile.getGender());
            ps.setString(5, profile.getState());
            ps.setString(6, profile.getCity());
            ps.setString(7, profile.getPincode());
            ps.setString(8, profile.getMobile());
            ps.setString(9, profile.getEmail());
            ps.setString(10, profile.getAddress());
            ps.setBoolean(11, profile.isVerified());
            ps.setString(12, json);
            ps.setString(13, now);
            ps.executeUpdate();
            return profile;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save user profile: " + e.getMessage(), e);
        }
    }

    public Map<String, Object> getProfileById(String citizenId) {
        String sql = "SELECT citizen_id, name, dob, gender, state, city, pincode, mobile, email, address, verified, updated_at FROM user_profiles WHERE citizen_id = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapProfileRow(rs);
                return null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load profile: " + e.getMessage(), e);
        }
    }

    public List<Map<String, Object>> listProfiles() {
        List<Map<String, Object>> out = new ArrayList<>();
        String sql = "SELECT citizen_id, name, dob, gender, state, city, pincode, mobile, email, address, verified, updated_at FROM user_profiles ORDER BY updated_at DESC";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(mapProfileRow(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list profiles: " + e.getMessage(), e);
        }
        return out;
    }

    private Map<String, Object> mapProfileRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getString("citizen_id"));
        m.put("citizenId", rs.getString("citizen_id"));
        m.put("name", rs.getString("name"));
        m.put("dob", rs.getString("dob"));
        m.put("gender", rs.getString("gender"));
        m.put("state", rs.getString("state"));
        m.put("city", rs.getString("city"));
        m.put("pincode", rs.getString("pincode"));
        m.put("mobile", rs.getString("mobile"));
        m.put("email", rs.getString("email"));
        m.put("address", rs.getString("address"));
        m.put("verified", rs.getBoolean("verified"));
        m.put("updatedAt", rs.getString("updated_at"));
        return m;
    }

    // ==================== WORKING / WORKFLOW STATES ====================

    public synchronized void saveWorkflowState(Map<String, Object> record) {
        if (record == null || record.get("requestId") == null) return;
        String requestId = String.valueOf(record.get("requestId"));
        String citizenId = extractCitizenId(record);
        String status = record.get("status") != null ? String.valueOf(record.get("status")) : "UNKNOWN";
        String intent = extractIntent(record);
        String queryText = extractQueryText(record);
        String approvalState = record.get("approvalState") != null ? String.valueOf(record.get("approvalState")) : null;
        long durationMs = record.get("durationMs") instanceof Number n ? n.longValue() : 0L;
        String createdAt = record.get("timestamp") != null ? String.valueOf(record.get("timestamp")) : IdGenerator.nowIso();
        String updatedAt = IdGenerator.nowIso();
        String json = toJson(record);

        String sql = """
                INSERT INTO workflow_states (
                    request_id, citizen_id, status, intent, query_text, approval_state, duration_ms, state_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (request_id) DO UPDATE SET
                    citizen_id = EXCLUDED.citizen_id,
                    status = EXCLUDED.status,
                    intent = EXCLUDED.intent,
                    query_text = EXCLUDED.query_text,
                    approval_state = EXCLUDED.approval_state,
                    duration_ms = EXCLUDED.duration_ms,
                    state_json = EXCLUDED.state_json,
                    updated_at = EXCLUDED.updated_at
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            ps.setString(2, citizenId);
            ps.setString(3, status);
            ps.setString(4, intent);
            ps.setString(5, queryText);
            ps.setString(6, approvalState);
            ps.setLong(7, durationMs);
            ps.setString(8, json);
            ps.setString(9, createdAt);
            ps.setString(10, updatedAt);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to persist workflow state: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> loadAllWorkflowStates(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        String sql = "SELECT state_json FROM workflow_states ORDER BY updated_at DESC LIMIT ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String json = rs.getString("state_json");
                    if (json != null && !json.isBlank()) {
                        out.add(objectMapper.readValue(json, Map.class));
                    }
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to load workflow states: " + e.getMessage(), e);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getWorkflowStateById(String requestId) {
        String sql = "SELECT state_json FROM workflow_states WHERE request_id = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String json = rs.getString("state_json");
                    return json != null ? objectMapper.readValue(json, Map.class) : null;
                }
                return null;
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to read workflow state: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getWorkflowStatesByCitizen(String citizenId) {
        List<Map<String, Object>> out = new ArrayList<>();
        String sql = "SELECT state_json FROM workflow_states WHERE citizen_id = ? ORDER BY updated_at DESC";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String json = rs.getString("state_json");
                    if (json != null && !json.isBlank()) {
                        out.add(objectMapper.readValue(json, Map.class));
                    }
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to list citizen workflow states: " + e.getMessage(), e);
        }
        return out;
    }

    public Map<String, Object> getStats() {
        long profiles = count("SELECT COUNT(*) FROM user_profiles");
        long accounts = count("SELECT COUNT(*) FROM user_accounts");
        long states = count("SELECT COUNT(*) FROM workflow_states");
        long awaiting = count("SELECT COUNT(*) FROM workflow_states WHERE status = 'READY_FOR_REVIEW'");
        long activeRefresh = count("SELECT COUNT(*) FROM refresh_tokens WHERE revoked_at IS NULL AND expires_at > NOW()");
        long auditEvents = count("SELECT COUNT(*) FROM audit_logs");
        return Map.of(
                "engine", "PostgreSQL",
                "jdbcUrl", jdbcUrl,
                "userAccountsCount", accounts,
                "userProfilesCount", profiles,
                "workflowStatesCount", states,
                "awaitingApprovalCount", awaiting,
                "activeRefreshTokens", activeRefresh,
                "auditLogsCount", auditEvents
        );
    }

    private long count(String sql) {
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            return 0L;
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private String extractCitizenId(Map<String, Object> record) {
        Object citizen = record.get("citizen");
        if (citizen instanceof CitizenProfile cp && cp.getId() != null) return cp.getId();
        if (citizen instanceof Map<?, ?> m) {
            Object id = ((Map<String, Object>) m).get("id");
            if (id == null) id = ((Map<String, Object>) m).get("citizenId");
            if (id != null) return String.valueOf(id);
        }
        return CitizenProfile.defaultDemoCitizen().getId();
    }

    private String extractIntent(Map<String, Object> record) {
        if (record.get("plan") instanceof Map<?, ?> m && m.get("intent") != null) {
            return String.valueOf(m.get("intent"));
        }
        return null;
    }

    private String extractQueryText(Map<String, Object> record) {
        if (record.get("request") instanceof Map<?, ?> m && m.get("text") != null) {
            return String.valueOf(m.get("text"));
        }
        return record.get("query") != null ? String.valueOf(record.get("query")) : "";
    }
}
