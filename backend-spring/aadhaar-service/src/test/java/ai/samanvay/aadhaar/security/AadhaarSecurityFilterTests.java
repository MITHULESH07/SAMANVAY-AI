package ai.samanvay.aadhaar.security;

import ai.samanvay.aadhaar.AadhaarController;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AadhaarSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final AadhaarSecurityFilter filter = new AadhaarSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);
    private final AadhaarController controller = new AadhaarController();

    @Test
    void anonymousAndInvalidTokenRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/aadhaar/records/CIT-2026-8841");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(401, res.getStatus());

        MockHttpServletRequest bad = new MockHttpServletRequest("GET", "/api/aadhaar/records/CIT-2026-8841");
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
    void citizenCannotReadOrUpdateAnotherCitizensAadhaarRecord() {
        AuthPrincipal citizenA = jwt.verifyAccessToken(
                jwt.generateAccessToken("CIT-A", "a@example.com", "A", Set.of("CITIZEN")));
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL, citizenA);

        ResponseEntity<?> getOther = controller.getRecord("CIT-2026-8841", req);
        assertEquals(403, getOther.getStatusCode().value());

        ResponseEntity<?> updateOther = controller.update(Map.of("citizenId", "CIT-2026-8841", "city", "Delhi"), req);
        assertEquals(403, updateOther.getStatusCode().value());
    }
}
