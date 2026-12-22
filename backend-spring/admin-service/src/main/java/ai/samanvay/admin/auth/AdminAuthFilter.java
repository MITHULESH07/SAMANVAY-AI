package ai.samanvay.admin.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Protects all /api/admin/** endpoints (except /api/admin/auth/login) with Bearer / X-Admin-Token authentication.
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
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())
                || !path.startsWith("/api/admin/")
                || "/api/admin/auth/login".equals(path)) {
            chain.doFilter(request, response);
            return;
        }

        String token = extractToken(request);
        AdminAuthService.Session session = authService.validate(token);
        if (session == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"Admin authentication required. Please log in.\"}}");
            return;
        }

        request.setAttribute("adminSession", session);
        chain.doFilter(request, response);
    }

    public static String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        String custom = request.getHeader("X-Admin-Token");
        return (custom != null && !custom.isBlank()) ? custom.trim() : null;
    }
}
