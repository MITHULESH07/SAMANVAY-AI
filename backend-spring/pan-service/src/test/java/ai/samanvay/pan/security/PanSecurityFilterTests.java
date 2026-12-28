package ai.samanvay.pan.security;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import ai.samanvay.pan.PanController;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PanSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final PanSecurityFilter filter = new PanSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);
    private final PanController controller = new PanController();

    @Test
    void anonymousAndInvalidTokenRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/pan/records/CIT-2026-8841");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(401, res.getStatus());

        MockHttpServletRequest bad = new MockHttpServletRequest("GET", "/api/pan/records/CIT-2026-8841");
        bad.addHeader("Authorization", "Bearer tampered.jwt.token");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(bad, badRes, new MockFilterChain());
        assertEquals(401, badRes.getStatus());
    }

    @Test
    void mcpEndpointRequiresInternalTokenOrAdmin() throws Exception {
        MockHttpServletRequest citizenReq = new MockHttpServletRequest("POST", "/mcp");
        citizenReq.addHeader("Authorization", "Bearer " + jwt.generateAccessToken("CIT-1", "c@example.com", "C", Set.of("CITIZEN")));
        MockHttpServletResponse citizenRes = new MockHttpServletResponse();
        filter.doFilter(citizenReq, citizenRes, new MockFilterChain());
        assertEquals(403, citizenRes.getStatus());

        MockHttpServletRequest internalReq = new MockHttpServletRequest("POST", "/mcp");
        internalReq.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, INTERNAL);
        MockHttpServletResponse internalRes = new MockHttpServletResponse();
        filter.doFilter(internalReq, internalRes, new MockFilterChain());
        assertEquals(200, internalRes.getStatus());
    }

    @Test
    void citizenCannotReadOrUpdateAnotherCitizensPanRecord() {
        AuthPrincipal citizenA = jwt.verifyAccessToken(
                jwt.generateAccessToken("CIT-A", "a@example.com", "A", Set.of("CITIZEN")));
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL, citizenA);

        assertEquals(403, controller.getRecord("CIT-2026-8841", req).getStatusCode().value());
        assertEquals(403, controller.update(Map.of("citizenId", "CIT-2026-8841", "city", "Delhi"), req).getStatusCode().value());
    }
}
