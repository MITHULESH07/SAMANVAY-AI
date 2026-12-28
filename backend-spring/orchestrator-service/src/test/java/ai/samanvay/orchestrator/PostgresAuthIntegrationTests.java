package ai.samanvay.orchestrator;

import ai.samanvay.common.security.PasswordHasher;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.RefreshTokenRecord;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.UserAccountRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in integration test exercising real PostgreSQL persistence for:
 * schema migration, registration (BCrypt + roles), email/phone lookup,
 * refresh token rotation & reuse revocation, and account lockout.
 *
 * Run explicitly with:
 *   RUN_PG_IT=true DB_URL=jdbc:postgresql://localhost:5432/samanvay DB_USERNAME=postgres DB_PASSWORD=... mvn test -pl orchestrator-service -Dtest=PostgresAuthIntegrationTests
 */
@EnabledIfEnvironmentVariable(named = "RUN_PG_IT", matches = "true")
class PostgresAuthIntegrationTests {

    @Test
    void fullAuthLifecycleAgainstLivePostgres() throws Exception {
        String url = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/samanvay");
        String user = System.getenv().getOrDefault("DB_USERNAME", "postgres");
        String pass = System.getenv().getOrDefault("DB_PASSWORD", "postgres");
        String jwtSecret = "pg-integration-test-jwt-secret-key-at-least-32-bytes!";

        ObjectMapper mapper = new ObjectMapper();
        CitizenJwtService jwt = new CitizenJwtService(jwtSecret, "samanvay-ai", 900, 604800, false, mapper);
        SamanvayDatabaseService db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, mapper);
        db.init(); // idempotent migration check

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String userId = "IT-CIT-" + suffix;
        String email = "it." + suffix + "@example.com";
        String phone = "+9199" + String.format("%08d", Math.abs(suffix.hashCode()) % 100_000_000);

        try {
            // 1. Register user with BCrypt hash & CITIZEN role
            String bcryptHash = jwt.hashPassword("Integration@2026!");
            db.saveAccount(userId, email, phone, "IT Citizen", bcryptHash, "", "BCRYPT", Set.of("CITIZEN"));

            UserAccountRecord byEmail = db.findAccountByEmailOrPhone(email);
            UserAccountRecord byPhone = db.findAccountByEmailOrPhone(phone);
            assertNotNull(byEmail);
            assertNotNull(byPhone);
            assertEquals(userId, byEmail.id());
            assertEquals(userId, byPhone.id());
            assertTrue(PasswordHasher.isBcryptHash(byEmail.passwordHash()));
            assertTrue(jwt.verifyPassword("Integration@2026!", byEmail.passwordHash(), byEmail.legacySalt()));
            assertTrue(byEmail.roles().contains("CITIZEN"));

            // 2. Refresh token storage (SHA-256 hash only) & rotation
            String rt1Raw = jwt.generateRefreshToken();
            String rt1Hash = jwt.hashRefreshToken(rt1Raw);
            db.storeRefreshToken("IT-RT1-" + suffix, userId, rt1Hash, Instant.now().plusSeconds(3600));
            RefreshTokenRecord loaded1 = db.findRefreshTokenByHash(rt1Hash);
            assertNotNull(loaded1);
            assertNull(loaded1.revokedAt());
            assertNotEquals(rt1Raw, loaded1.tokenHash());

            String rt2Raw = jwt.generateRefreshToken();
            String rt2Hash = jwt.hashRefreshToken(rt2Raw);
            db.storeRefreshToken("IT-RT2-" + suffix, userId, rt2Hash, Instant.now().plusSeconds(3600));
            db.revokeRefreshToken("IT-RT1-" + suffix, "IT-RT2-" + suffix);

            RefreshTokenRecord revoked1 = db.findRefreshTokenByHash(rt1Hash);
            assertNotNull(revoked1.revokedAt());
            assertEquals("IT-RT2-" + suffix, revoked1.replacedByTokenId());

            // 3. Revoke all active sessions (reuse mitigation / logout-all)
            int revokedAll = db.revokeAllUserRefreshTokens(userId);
            assertEquals(1, revokedAll);
            assertNotNull(db.findRefreshTokenByHash(rt2Hash).revokedAt());

            // 4. Failed login attempts & account lockout
            for (int i = 0; i < 3; i++) {
                db.recordLoginFailure(userId, 3, 15);
            }
            UserAccountRecord locked = db.findAccountById(userId);
            assertEquals(3, locked.failedLoginAttempts());
            assertNotNull(locked.lockedUntil());
            assertTrue(locked.lockedUntil().isAfter(Instant.now()));

            db.resetLoginFailures(userId);
            UserAccountRecord unlocked = db.findAccountById(userId);
            assertEquals(0, unlocked.failedLoginAttempts());
            assertNull(unlocked.lockedUntil());
        } finally {
            try (Connection conn = DriverManager.getConnection(url, user, pass)) {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM user_accounts WHERE citizen_id = ?")) {
                    ps.setString(1, userId);
                    ps.executeUpdate();
                }
            }
        }
    }
}
