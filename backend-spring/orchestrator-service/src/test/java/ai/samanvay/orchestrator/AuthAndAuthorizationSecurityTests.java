package ai.samanvay.orchestrator;

import ai.samanvay.common.security.AccountStatus;
import ai.samanvay.common.security.PasswordHasher;
import ai.samanvay.orchestrator.ai.AiPlannerService;
import ai.samanvay.orchestrator.ai.LlmClientService;
import ai.samanvay.orchestrator.ai.PlannerEvaluationService;
import ai.samanvay.orchestrator.auth.CitizenAuthController;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.auth.LoginRateLimiter;
import ai.samanvay.orchestrator.auth.SecurityConfig;
import ai.samanvay.orchestrator.controller.OrchestratorController;
import ai.samanvay.orchestrator.controller.ProfileController;
import ai.samanvay.orchestrator.data.RequestHistoryStore;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.RefreshTokenRecord;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.UserAccountRecord;
import ai.samanvay.orchestrator.events.OrchestrationEventBus;
import ai.samanvay.orchestrator.service.ApprovalService;
import ai.samanvay.orchestrator.service.ExternalMcpClientService;
import ai.samanvay.orchestrator.service.OrchestratorService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.*;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end security tests exercising the REAL Spring Security filter chain,
 * JWT validation, refresh-token rotation & reuse detection, RBAC, and ownership checks.
 */
@WebMvcTest(controllers = {CitizenAuthController.class, ProfileController.class, OrchestratorController.class})
@Import({SecurityConfig.class, CitizenJwtFilter.class, CitizenJwtService.class, LoginRateLimiter.class})
@TestPropertySource(properties = {
        "samanvay.jwt.secret=test-orchestrator-jwt-secret-key-at-least-32-bytes-long!",
        "samanvay.jwt.issuer=samanvay-ai",
        "samanvay.jwt.access-ttl-seconds=900",
        "samanvay.jwt.refresh-ttl-seconds=604800",
        "samanvay.internal.token=test-internal-service-token-123456",
        "samanvay.auth.rate-limit-per-minute=10",
        "samanvay.auth.cors-allowed-origins=http://localhost:5173"
})
class AuthAndAuthorizationSecurityTests {

    private static final String INTERNAL_TOKEN = "test-internal-service-token-123456";

    @Autowired private MockMvc mockMvc;
    @Autowired private CitizenJwtService jwtService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LoginRateLimiter rateLimiter;

    @MockitoBean private SamanvayDatabaseService db;
    @MockitoBean private OrchestratorService orchestratorService;
    @MockitoBean private ApprovalService approvalService;
    @MockitoBean private ExternalMcpClientService mcpClientService;
    @MockitoBean private AiPlannerService aiPlannerService;
    @MockitoBean private PlannerEvaluationService evaluationService;
    @MockitoBean private LlmClientService llmClientService;
    @MockitoBean private OrchestrationEventBus eventBus;
    @MockitoBean private RequestHistoryStore historyStore;

    private String citizenAToken;
    private String citizenBToken;
    private String operatorToken;
    private String adminToken;

    @BeforeEach
    void setup() {
        citizenAToken = jwtService.generateAccessToken("CIT-A", "a@example.com", "Citizen A", Set.of("CITIZEN"));
        citizenBToken = jwtService.generateAccessToken("CIT-B", "b@example.com", "Citizen B", Set.of("CITIZEN"));
        operatorToken = jwtService.generateAccessToken("OPR-1", "op@example.com", "Operator One", Set.of("OPERATOR"));
        adminToken = jwtService.generateAccessToken("ADM-1", "admin@example.com", "Admin One", Set.of("ADMIN"));
        rateLimiter.reset("127.0.0.1");
        rateLimiter.reset("127.0.0.1:a@example.com");
    }

    // ==================== AUTHENTICATION ====================

    @Test
    void anonymousUserCannotAccessProtectedEndpoints() throws Exception {
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/profiles")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/orchestrate").contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"hi\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/admin/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedAndInvalidSignatureJwtRejected() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer malformed.token.here"))
                .andExpect(status().isUnauthorized());

        String tampered = citizenAToken.substring(0, citizenAToken.length() - 3) + "xxx";
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void registerRejectsWeakPasswordAndIdNumbers() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test\",\"email\":\"t@example.com\",\"phone\":\"+919999999999\",\"password\":\"weak\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test\",\"email\":\"t@example.com\",\"phone\":\"+919999999999\",\"password\":\"Strong@123\",\"aadhaarNumber\":\"123456789012\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerSucceedsAndSetsHttpOnlyRefreshCookie() throws Exception {
        when(db.findAccountByEmail("new@example.com")).thenReturn(null);
        when(db.phoneExists("+919876543210")).thenReturn(false);
        when(db.findAccountById(anyString())).thenAnswer(inv -> new UserAccountRecord(
                inv.getArgument(0), "new@example.com", "+919876543210", "New Citizen",
                "hashed", "", "BCRYPT", AccountStatus.ACTIVE, 0, null, Set.of("CITIZEN"), "2026-01-01", "2026-01-01"
        ));

        MvcResult res = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"New Citizen\",\"email\":\"new@example.com\",\"phone\":\"+919876543210\",\"password\":\"Strong@123\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("CITIZEN"))
                .andReturn();

        String setCookie = res.getResponse().getHeader("Set-Cookie");
        assertCookieContainsHttpOnly(setCookie);
        verify(db).storeRefreshToken(anyString(), anyString(), anyString(), any(Instant.class));
    }

    @Test
    void duplicateEmailAndPhoneRejectedWithConflict() throws Exception {
        UserAccountRecord existing = new UserAccountRecord(
                "CIT-1", "dup@example.com", "+919876543210", "Existing",
                "hash", "", "BCRYPT", AccountStatus.ACTIVE, 0, null, Set.of("CITIZEN"), "now", "now"
        );
        when(db.findAccountByEmail("dup@example.com")).thenReturn(existing);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Dup\",\"email\":\"dup@example.com\",\"phone\":\"+919111111111\",\"password\":\"Strong@123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("EMAIL_EXISTS"));

        when(db.findAccountByEmail("other@example.com")).thenReturn(null);
        when(db.phoneExists("+919876543210")).thenReturn(true);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Dup2\",\"email\":\"other@example.com\",\"phone\":\"+919876543210\",\"password\":\"Strong@123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PHONE_EXISTS"));
    }

    @Test
    void loginRejectsInvalidPasswordAndDisabledAccount() throws Exception {
        String hash = PasswordHasher.hashBcrypt("Correct@123");
        UserAccountRecord active = new UserAccountRecord(
                "CIT-A", "a@example.com", "+919000000001", "Citizen A",
                hash, "", "BCRYPT", AccountStatus.ACTIVE, 0, null, Set.of("CITIZEN"), "now", "now"
        );
        when(db.findAccountByEmailOrPhone("a@example.com")).thenReturn(active);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@example.com\",\"password\":\"Wrong@123\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.message").value("Invalid credentials."));

        UserAccountRecord disabled = new UserAccountRecord(
                "CIT-D", "disabled@example.com", null, "Disabled",
                hash, "", "BCRYPT", AccountStatus.DISABLED, 0, null, Set.of("CITIZEN"), "now", "now"
        );
        when(db.findAccountByEmailOrPhone("disabled@example.com")).thenReturn(disabled);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"disabled@example.com\",\"password\":\"Correct@123\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void refreshTokenRotationAndReuseDetection() throws Exception {
        String rawRefresh = "raw-valid-refresh-token-xyz";
        String hash = jwtService.hashRefreshToken(rawRefresh);
        RefreshTokenRecord activeToken = new RefreshTokenRecord(
                "RT-1", "CIT-A", hash, Instant.now().plusSeconds(3600), null, null, Instant.now()
        );
        UserAccountRecord user = new UserAccountRecord(
                "CIT-A", "a@example.com", "+919000000001", "Citizen A",
                "h", "", "BCRYPT", AccountStatus.ACTIVE, 0, null, Set.of("CITIZEN"), "now", "now"
        );
        when(db.findRefreshTokenByHash(hash)).thenReturn(activeToken);
        when(db.findAccountById("CIT-A")).thenReturn(user);

        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie("samanvay_rt", rawRefresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").value(not(rawRefresh)));

        verify(db).revokeRefreshToken(eq("RT-1"), anyString());

        // Now simulate reuse of revoked token -> revokes ALL user sessions!
        RefreshTokenRecord revoked = new RefreshTokenRecord(
                "RT-1", "CIT-A", hash, Instant.now().plusSeconds(3600), Instant.now().minusSeconds(10), "RT-2", Instant.now()
        );
        when(db.findRefreshTokenByHash(hash)).thenReturn(revoked);

        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie("samanvay_rt", rawRefresh)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("REFRESH_TOKEN_REUSED"));

        verify(db).revokeAllUserRefreshTokens("CIT-A");
    }

    // ==================== AUTHORIZATION & OWNERSHIP ====================

    @Test
    void citizenAndOperatorCannotAccessAdminEndpoints() throws Exception {
        mockMvc.perform(get("/api/auth/admin/users").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/auth/admin/users").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/auth/admin/audit-logs").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());

        when(db.listAllAccounts()).thenReturn(List.of());
        mockMvc.perform(get("/api/auth/admin/users").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void citizenACannotAccessCitizenBProfileOrImpersonate() throws Exception {
        mockMvc.perform(get("/api/profiles/CIT-B").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/profiles/CIT-B/states").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/orchestrate")
                        .header("Authorization", "Bearer " + citizenAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"update address\",\"citizen\":{\"citizenId\":\"CIT-B\"}}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCannotModifyCitizenProfileOrApproveCitizenRequestWithoutConsent() throws Exception {
        mockMvc.perform(put("/api/profiles/CIT-A")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tampered\"}"))
                .andExpect(status().isForbidden());

        when(historyStore.getById("REQ-1")).thenReturn(Map.of(
                "requestId", "REQ-1",
                "citizen", Map.of("id", "CIT-A"),
                "status", "READY_FOR_REVIEW"
        ));

        // Valid SSE query token works on /api/orchestrate/{id}/events
        mockMvc.perform(get("/api/orchestrate/REQ-1/events").param("token", citizenAToken))
                .andExpect(status().isOk());

        // Missing token on SSE rejected
        mockMvc.perform(get("/api/orchestrate/REQ-1/events"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/orchestrate/REQ-1/approve")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // Valid SSE query token works on /api/orchestrate/{id}/events
        mockMvc.perform(get("/api/orchestrate/REQ-1/events").param("token", citizenAToken))
                .andExpect(status().isOk());

        // Missing token on SSE rejected
        mockMvc.perform(get("/api/orchestrate/REQ-1/events"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/orchestrate/REQ-1/approve")
                        .header("Authorization", "Bearer " + citizenBToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void internalEndpointsRequireValidInternalToken() throws Exception {
        mockMvc.perform(get("/internal/profiles")).andExpect(status().isForbidden());
        mockMvc.perform(get("/internal/profiles").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/internal/profiles").header("X-Internal-Service-Token", "wrong"))
                .andExpect(status().isForbidden());

        when(db.listProfiles()).thenReturn(List.of());
        mockMvc.perform(get("/internal/profiles").header("X-Internal-Service-Token", INTERNAL_TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void bruteForceLoginGetsRateLimited() throws Exception {
        when(db.findAccountByEmailOrPhone(anyString())).thenReturn(null);
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"brute@example.com\",\"password\":\"Wrong@123\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"brute@example.com\",\"password\":\"Wrong@123\"}"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void corsRejectsUntrustedOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header("Origin", "https://evil.example.com")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfBlocksCrossOriginRefreshAndLogoutWithCookie() throws Exception {
        // Cross-origin Origin header is rejected with 403 at CORS layer
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("samanvay_rt", "any-token"))
                        .header("Origin", "https://evil.example.com"))
                .andExpect(status().isForbidden());

        // Cross-origin Referer header (without Origin) is rejected with 403 CSRF_REJECTED at controller layer
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("samanvay_rt", "any-token"))
                        .header("Referer", "https://evil.example.com/attack"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_REJECTED"));

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(new Cookie("samanvay_rt", "any-token"))
                        .header("Referer", "https://evil.example.com/attack"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_REJECTED"));

        // Trusted origin passes CSRF check
        mockMvc.perform(post("/api/auth/logout")
                        .cookie(new Cookie("samanvay_rt", "any-token"))
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isOk());
    }

    private void assertCookieContainsHttpOnly(String setCookie) {
        org.junit.jupiter.api.Assertions.assertNotNull(setCookie);
        org.junit.jupiter.api.Assertions.assertTrue(setCookie.contains("HttpOnly"), "Cookie must be HttpOnly");
        org.junit.jupiter.api.Assertions.assertTrue(setCookie.contains("SameSite=Lax"), "Cookie must set SameSite=Lax");
    }
}
