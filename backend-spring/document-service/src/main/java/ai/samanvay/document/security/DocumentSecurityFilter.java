package ai.samanvay.document.security;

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
public class DocumentSecurityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(DocumentSecurityFilter.class);
    private final JwtTokenUtil jwtTokenUtil;
    private final String internalToken;

    @Autowired
    public DocumentSecurityFilter(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String jwtSecret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String jwtIssuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long ttl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolvedJwt = SecretValidation.resolveJwtSecret(jwtSecret, profiles, "document-service", log::warn);
        this.jwtTokenUtil = new JwtTokenUtil(resolvedJwt, jwtIssuer, ttl);
        this.internalToken = SecretValidation.resolveInternalServiceToken(
                internalToken, profiles, "document-service", log::warn);
    }

    public DocumentSecurityFilter(String jwtSecret, String jwtIssuer, long ttl, String internalToken) {
        this(jwtSecret, jwtIssuer, ttl, internalToken, null);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(req.getMethod())
                || "/actuator/health".equals(path)
                || "/api/documents/templates".equals(path)) {
            chain.doFilter(req, res);
            return;
        }
        String providedInternal = req.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER);
        if (SecurityConstants.isValidInternalToken(internalToken, providedInternal)) {
            req.setAttribute(SecurityConstants.ATTR_INTERNAL_CALL, Boolean.TRUE);
            chain.doFilter(req, res);
            return;
        }
        String token = SecurityConstants.extractBearerToken(req.getHeader(SecurityConstants.AUTHORIZATION_HEADER));
        AuthPrincipal principal = jwtTokenUtil.verifyAccessToken(token);
        if (principal == null) {
            res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            res.setContentType("application/json");
            res.getWriter().write("{\"success\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"Valid JWT authentication required.\"}}");
            return;
        }
        req.setAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL, principal);
        chain.doFilter(req, res);
    }
}
