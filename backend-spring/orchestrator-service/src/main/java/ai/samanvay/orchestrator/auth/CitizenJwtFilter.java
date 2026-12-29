package ai.samanvay.orchestrator.auth;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Spring Security filter that:
 * 1. Verifies HS256 Bearer JWT (strictly from Authorization header — NO query-param tokens!)
 *    and populates SecurityContextHolder with verified AuthPrincipal & ROLE_* authorities.
 * 2. Protects /internal/** endpoints with constant-time X-Internal-Service-Token verification.
 */
@Component
public class CitizenJwtFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CitizenJwtFilter.class);

    private final CitizenJwtService jwtService;
    private final String internalServiceToken;

    public CitizenJwtFilter(
            CitizenJwtService jwtService,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalServiceToken) {
        this.jwtService = jwtService;
        this.internalServiceToken = internalServiceToken != null ? internalServiceToken.trim() : "";
        if (this.internalServiceToken.isBlank()) {
            log.warn("INTERNAL_SERVICE_TOKEN is not set on orchestrator-service; /internal/** endpoints will reject external calls unless matching token is provided.");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        // Internal service-to-service endpoints require X-Internal-Service-Token
        if (path.startsWith("/internal/")) {
            String provided = request.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER);
            if (!SecurityConstants.isValidInternalToken(internalServiceToken, provided)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json");
                response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"FORBIDDEN\",\"message\":\"Valid internal service token required.\"}}");
                return;
            }
            request.setAttribute(SecurityConstants.ATTR_INTERNAL_CALL, Boolean.TRUE);
            UsernamePasswordAuthenticationToken internalAuth = new UsernamePasswordAuthenticationToken(
                    "internal-service", null, List.of(new SimpleGrantedAuthority("ROLE_INTERNAL")));
            SecurityContextHolder.getContext().setAuthentication(internalAuth);
            chain.doFilter(request, response);
            return;
        }

        // Authenticate Bearer JWT if present (and ?token= ONLY on SSE events endpoint)
        String token = extractToken(request);
        if (token != null) {
            AuthPrincipal principal = jwtService.verifyAccessToken(token);
            if (principal != null) {
                List<SimpleGrantedAuthority> authorities = principal.roles().stream()
                        .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r)
                        .map(SimpleGrantedAuthority::new)
                        .toList();
                UsernamePasswordAuthenticationToken auth =
                        new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(auth);
                request.setAttribute(SecurityConstants.ATTR_AUTH_PRINCIPAL, principal);
            }
        }

        chain.doFilter(request, response);
    }

    public static String extractToken(HttpServletRequest request) {
        return SecurityConstants.extractBearerToken(request.getHeader(SecurityConstants.AUTHORIZATION_HEADER));
    }

    public static AuthPrincipal currentPrincipal() {
        var ctx = SecurityContextHolder.getContext();
        if (ctx != null && ctx.getAuthentication() != null
                && ctx.getAuthentication().getPrincipal() instanceof AuthPrincipal p) {
            return p;
        }
        return null;
    }
}
