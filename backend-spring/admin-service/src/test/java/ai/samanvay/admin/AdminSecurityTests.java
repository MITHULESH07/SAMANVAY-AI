package ai.samanvay.admin;

import ai.samanvay.admin.auth.AdminAuthController;
import ai.samanvay.admin.auth.AdminAuthFilter;
import ai.samanvay.admin.auth.AdminAuthService;
import ai.samanvay.admin.auth.AdminSecurityConfig;
import ai.samanvay.admin.controller.AdminController;
import ai.samanvay.common.security.JwtTokenUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AdminAuthController.class, AdminController.class})
@Import({AdminSecurityConfig.class, AdminAuthFilter.class, AdminAuthService.class})
@TestPropertySource(properties = {
        "samanvay.jwt.secret=test-admin-jwt-secret-key-at-least-32-bytes-long-abc!",
        "samanvay.jwt.issuer=samanvay-ai",
        "samanvay.jwt.access-ttl-seconds=900",
        "samanvay.internal.token=test-internal-token-abc"
})
class AdminSecurityTests {

    @Autowired private MockMvc mockMvc;
    private JwtTokenUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtTokenUtil("test-admin-jwt-secret-key-at-least-32-bytes-long-abc!", "samanvay-ai", 900);
    }

    @Test
    void anonymousCannotAccessAdminEndpoints() throws Exception {
        mockMvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/profiles")).andExpect(status().isUnauthorized());
    }

    @Test
    void citizenCannotAccessAdminOrOperatorEndpoints() throws Exception {
        String citizen = jwtUtil.generateAccessToken("CIT-1", "c@example.com", "Citizen", Set.of("CITIZEN"));
        mockMvc.perform(get("/api/admin/dashboard").header("Authorization", "Bearer " + citizen))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/profiles").header("Authorization", "Bearer " + citizen))
                .andExpect(status().isForbidden());
    }

    @Test
    void operatorCanViewOperationalDashboardButNotAdminOnlyEndpoints() throws Exception {
        String operator = jwtUtil.generateAccessToken("OPR-1", "o@example.com", "Operator", Set.of("OPERATOR"));
        mockMvc.perform(get("/api/admin/dashboard").header("Authorization", "Bearer " + operator))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/profiles").header("Authorization", "Bearer " + operator))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/db-stats").header("Authorization", "Bearer " + operator))
                .andExpect(status().isForbidden());
    }
}
