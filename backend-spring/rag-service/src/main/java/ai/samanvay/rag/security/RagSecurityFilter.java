package ai.samanvay.rag.security;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecretValidation;
import ai.samanvay.common.security.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
public class RagSecurityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RagSecurityFilter.class);
    private final JwtTokenUtil jwtTokenUtil;
    private final String internalToken;

    @Autowired
    public RagSecurityFilter(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String jwtSecret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String jwtIssuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long ttl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolvedJwt = SecretValidation.resolveJwtSecret(jwtSecret, profiles, "rag-service", log::warn);
        this.jwtTokenUtil = new JwtTokenUtil(resolvedJwt, jwtIssuer, ttl);
        this.internalToken = SecretValidation.resolveInternalServiceToken(
                internalToken, profiles, "rag-service", log::warn);
    }

    public RagSecurityFilter(String jwtSecret, String jwtIssuer, long ttl, String internalToken) {
        this(jwtSecret, jwtIssuer, ttl, internalToken, null);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        String method = req.getMethod();
        if ("OPTIONS".equalsIgnoreCase(method) || "/actuator/health".equals(path)) {
            chain.doFilter(req, res);
            return;
        }

        // Internal endpoints require X-Internal-Service-Token
        if (path.startsWith("/internal/")) {
            if (!SecurityConstants.isValidInternalToken(internalToken, req.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER))) {
                writeError(res, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", "Valid internal service token required.");
                return;
            }
            req.setAttribute(SecurityConstants.ATTR_INTERNAL_CALL, Boolean.TRUE);
            chain.doFilter(req, res);
            return;
        }

        // Public read-only knowledge base browse/search
        boolean isPublicRead = "/api/rag/search".equals(path)
                || ("GET".equalsIgnoreCase(method) && path.startsWith("/api/rag/documents"));
        if (isPublicRead) {
            chain.doFilter(req, res);
            return;
        }

        // Upload & Delete require internal token OR ADMIN/OPERATOR JWT
        if (SecurityConstants.isValidInternalToken(internalToken, req.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER))) {
            req.setAttribute(SecurityConstants.ATTR_INTERNAL_CALL, Boolean.TRUE);
            chain.doFilter(req, res);
            return;
        }

        AuthPrincipal principal = jwtTokenUtil.verifyAccessToken(
                SecurityConstants.extractBearerToken(req.getHeader(SecurityConstants.AUTHORIZATION_HEADER)));
        if (principal == null) {
            writeError(res, HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHORIZED", "Valid JWT authentication required.");
            return;
        }
        if (!principal.isAdmin() && !principal.isOperator()) {
            writeError(res, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", "Admin or operator privileges required to modify knowledge base documents.");
            return;
        }
        req.setAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL, principal);
        chain.doFilter(req, res);
    }

    private void writeError(HttpServletResponse res, int status, String code, String msg) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + msg + "\"}}");
    }
}
