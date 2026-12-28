package ai.samanvay.rag.security;

import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RagSecurityFilterTests {

    private static final String SECRET = "test-downstream-jwt-secret-key-at-least-32-bytes-long!";
    private static final String INTERNAL = "test-internal-token-xyz";
    private final RagSecurityFilter filter = new RagSecurityFilter(SECRET, "samanvay-ai", 900, INTERNAL);
    private final JwtTokenUtil jwt = new JwtTokenUtil(SECRET, "samanvay-ai", 900);

    @Test
    void citizenCannotUploadOrDeleteDocuments() throws Exception {
        String citizen = jwt.generateAccessToken("CIT-1", "c@example.com", "C", Set.of("CITIZEN"));
        MockHttpServletRequest upload = new MockHttpServletRequest("POST", "/api/rag/documents/upload");
        upload.addHeader("Authorization", "Bearer " + citizen);
        MockHttpServletResponse uploadRes = new MockHttpServletResponse();
        filter.doFilter(upload, uploadRes, new MockFilterChain());
        assertEquals(403, uploadRes.getStatus());

        MockHttpServletRequest del = new MockHttpServletRequest("DELETE", "/api/rag/documents/doc-1");
        del.addHeader("Authorization", "Bearer " + citizen);
        MockHttpServletResponse delRes = new MockHttpServletResponse();
        filter.doFilter(del, delRes, new MockFilterChain());
        assertEquals(403, delRes.getStatus());
    }

    @Test
    void adminAndOperatorCanUploadDocuments() throws Exception {
        String admin = jwt.generateAccessToken("ADM-1", "a@example.com", "A", Set.of("ADMIN"));
        MockHttpServletRequest upload = new MockHttpServletRequest("POST", "/api/rag/documents/upload");
        upload.addHeader("Authorization", "Bearer " + admin);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(upload, res, new MockFilterChain());
        assertEquals(200, res.getStatus());
    }

    @Test
    void anonymousRejectedOnUploadAndInternalEndpoints() throws Exception {
        MockHttpServletRequest upload = new MockHttpServletRequest("POST", "/api/rag/documents/upload");
        MockHttpServletResponse uploadRes = new MockHttpServletResponse();
        filter.doFilter(upload, uploadRes, new MockFilterChain());
        assertEquals(401, uploadRes.getStatus());

        MockHttpServletRequest internal = new MockHttpServletRequest("GET", "/internal/rag/health");
        MockHttpServletResponse internalRes = new MockHttpServletResponse();
        filter.doFilter(internal, internalRes, new MockFilterChain());
        assertEquals(403, internalRes.getStatus());

        MockHttpServletRequest internalOk = new MockHttpServletRequest("GET", "/internal/rag/health");
        internalOk.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, INTERNAL);
        MockHttpServletResponse internalOkRes = new MockHttpServletResponse();
        filter.doFilter(internalOk, internalOkRes, new MockFilterChain());
        assertEquals(200, internalOkRes.getStatus());
    }
}
