package ai.samanvay.admin.auth;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Validates unified HS256 Bearer JWT and populates Spring SecurityContext with ROLE_* authorities.
 */
@Component
public class AdminAuthFilter extends OncePerRequestFilter {

    private final AdminAuthService authService;

    public AdminAuthFilter(AdminAuthService authService) {
        this.authService = authService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        String token = extractToken(request);
        if (token != null) {
            AuthPrincipal principal = authService.verify(token);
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
