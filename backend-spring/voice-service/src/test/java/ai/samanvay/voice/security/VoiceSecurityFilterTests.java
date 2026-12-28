package ai.samanvay.voice.security;

import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class VoiceSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final VoiceSecurityFilter filter = new VoiceSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);

    @Test
    void anonymousAndInvalidTokenRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/voice/transcribe");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(401, res.getStatus());

        MockHttpServletRequest bad = new MockHttpServletRequest("POST", "/api/voice/speak");
        bad.addHeader("Authorization", "Bearer bad.token.value");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(bad, badRes, new MockFilterChain());
        assertEquals(401, badRes.getStatus());
    }

    @Test
    void validJwtAndInternalTokenAccepted() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/voice/speak");
        req.addHeader("Authorization", "Bearer " + jwt.generateAccessToken("CIT-1", "c@example.com", "C", Set.of("CITIZEN")));
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertEquals(200, res.getStatus());

        MockHttpServletRequest internal = new MockHttpServletRequest("POST", "/api/voice/speak");
        internal.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, INTERNAL);
        MockHttpServletResponse internalRes = new MockHttpServletResponse();
        filter.doFilter(internal, internalRes, new MockFilterChain());
        assertEquals(200, internalRes.getStatus());
    }
}
