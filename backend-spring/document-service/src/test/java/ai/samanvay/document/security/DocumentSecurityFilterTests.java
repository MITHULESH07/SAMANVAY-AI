package ai.samanvay.document.security;

import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DocumentSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final DocumentSecurityFilter filter = new DocumentSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);

    @Test
    void anonymousAndInvalidTokenRejectedOnVerify() throws Exception {
        MockHttpServletRequest anon = new MockHttpServletRequest("POST", "/api/documents/verify");
        MockHttpServletResponse anonRes = new MockHttpServletResponse();
        filter.doFilter(anon, anonRes, new MockFilterChain());
        assertEquals(401, anonRes.getStatus());

        MockHttpServletRequest bad = new MockHttpServletRequest("POST", "/api/documents/verify");
        bad.addHeader("Authorization", "Bearer invalid.token.here");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(bad, badRes, new MockFilterChain());
        assertEquals(401, badRes.getStatus());
    }

    @Test
    void validJwtAndInternalTokenAccepted() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/documents/verify");
        req.addHeader("Authorization", "Bearer " + jwt.generateAccessToken("CIT-1", "c@example.com", "C", Set.of("CITIZEN")));
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(200, res.getStatus());

        MockHttpServletRequest internal = new MockHttpServletRequest("POST", "/api/documents/verify");
        internal.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, INTERNAL);
        MockHttpServletResponse internalRes = new MockHttpServletResponse();
        filter.doFilter(internal, internalRes, new MockFilterChain());
        assertEquals(200, internalRes.getStatus());
        assertEquals(Boolean.TRUE, internal.getAttribute(SecurityConstants.ATTR_INTERNAL_CALL));
    }

    @Test
    void templatesEndpointRemainsPublic() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/documents/templates");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(200, res.getStatus());
    }
}
