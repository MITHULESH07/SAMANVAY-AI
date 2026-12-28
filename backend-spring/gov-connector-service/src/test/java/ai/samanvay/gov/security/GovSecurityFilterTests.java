package ai.samanvay.gov.security;

import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GovSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final GovSecurityFilter filter = new GovSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);

    @Test
    void anonymousRejectedOnProtectedEndpoints() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/applications");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(401, res.getStatus());
    }

    @Test
    void invalidJwtRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/applications");
        req.addHeader("Authorization", "Bearer bad.jwt.token");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(401, res.getStatus());
    }

    @Test
    void validJwtPassesAndAttachesPrincipal() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/applications");
        req.addHeader("Authorization", "Bearer " + jwt.generateAccessToken("CIT-1", "c@example.com", "C", Set.of("CITIZEN")));
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(200, res.getStatus());
        assertNotNull(req.getAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL));
    }

    @Test
    void internalEndpointEnforcesInternalToken() throws Exception {
        MockHttpServletRequest bad = new MockHttpServletRequest("POST", "/internal/mcp/execute/verify_identity");
        bad.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, "wrong");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(bad, badRes, new MockFilterChain());
        assertEquals(403, badRes.getStatus());

        MockHttpServletRequest ok = new MockHttpServletRequest("POST", "/internal/mcp/execute/verify_identity");
        ok.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, INTERNAL);
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        filter.doFilter(ok, okRes, new MockFilterChain());
        assertEquals(200, okRes.getStatus());
        assertEquals(Boolean.TRUE, ok.getAttribute(SecurityConstants.ATTR_INTERNAL_CALL));
    }
}
