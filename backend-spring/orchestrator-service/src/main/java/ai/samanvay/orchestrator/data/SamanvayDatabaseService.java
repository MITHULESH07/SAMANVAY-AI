package ai.samanvay.orchestrator.data;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;

/**
 * PostgreSQL persistence layer storing EVERY user's account, profile, and working/workflow state.
 * Configured via DB_URL / DB_USERNAME / DB_PASSWORD (defaults to jdbc:postgresql://localhost:5432/samanvay).
 */
@Service
public class SamanvayDatabaseService {

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final String demoCitizenPassword;
    private final CitizenJwtService jwtService;
    private final ObjectMapper objectMapper;

    public SamanvayDatabaseService(
            @Value("${samanvay.db.url:jdbc:postgresql://localhost:5432/samanvay}") String jdbcUrl,
            @Value("${samanvay.db.username:postgres}") String username,
            @Value("${samanvay.db.password:${PGPASSWORD:postgres}}") String password,
            @Value("${samanvay.demo-citizen.password:${DEMO_CITIZEN_PASSWORD:password123}}") String demoCitizenPassword,
            CitizenJwtService jwtService,
            ObjectMapper objectMapper) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.demoCitizenPassword = demoCitizenPassword;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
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
                        citizen_id    VARCHAR(128) PRIMARY KEY,
                        email         VARCHAR(255) UNIQUE NOT NULL,
                        name          VARCHAR(255),
                        password_hash VARCHAR(255) NOT NULL,
                        salt          VARCHAR(128) NOT NULL,
                        created_at    VARCHAR(64),
                        updated_at    VARCHAR(64)
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_workflow_citizen ON workflow_states(citizen_id)");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize PostgreSQL database (" + jdbcUrl + "): " + e.getMessage(), e);
        }

        if (listProfiles().isEmpty()) {
            saveProfile(CitizenProfile.defaultDemoCitizen());
        }
        CitizenProfile def = CitizenProfile.defaultDemoCitizen();
        if (findAccountByEmail(def.getEmail()) == null) {
            String salt = jwtService.generateSalt();
            String hash = jwtService.hashPassword(demoCitizenPassword, salt);
            saveAccount(def.getId(), def.getEmail().toLowerCase(), def.getName(), hash, salt);
        }
    }

    private Connection getConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    // ==================== CITIZEN AUTH ACCOUNTS ====================

    public synchronized void saveAccount(String citizenId, String email, String name, String passwordHash, String salt) {
        String now = IdGenerator.nowIso();
        String sql = """
                INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (citizen_id) DO UPDATE SET
                    email = EXCLUDED.email,
                    name = EXCLUDED.name,
                    password_hash = EXCLUDED.password_hash,
                    salt = EXCLUDED.salt,
                    updated_at = EXCLUDED.updated_at
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            ps.setString(2, email.toLowerCase());
            ps.setString(3, name);
            ps.setString(4, passwordHash);
            ps.setString(5, salt);
            ps.setString(6, now);
            ps.setString(7, now);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save user account: " + e.getMessage(), e);
        }
    }

    public Map<String, Object> findAccountByEmail(String email) {
        if (email == null || email.isBlank()) return null;
        String sql = "SELECT citizen_id, email, name, password_hash, salt FROM user_accounts WHERE LOWER(email) = LOWER(?)";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, email.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Map.of(
                            "citizenId", rs.getString("citizen_id"),
                            "email", rs.getString("email"),
                            "name", rs.getString("name"),
                            "passwordHash", rs.getString("password_hash"),
                            "salt", rs.getString("salt")
                    );
                }
                return null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to query user account: " + e.getMessage(), e);
        }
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
        return Map.of(
                "engine", "PostgreSQL",
                "jdbcUrl", jdbcUrl,
                "userAccountsCount", accounts,
                "userProfilesCount", profiles,
                "workflowStatesCount", states,
                "awaitingApprovalCount", awaiting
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
