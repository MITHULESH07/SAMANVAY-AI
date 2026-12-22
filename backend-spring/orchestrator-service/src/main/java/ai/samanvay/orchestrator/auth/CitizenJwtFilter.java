package ai.samanvay.orchestrator.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * Verifies HS256 JWT on protected Citizen endpoints (/api/orchestrate/**, /api/agents/**, /api/mcp/**, /api/profiles/**).
 * Also accepts ?token=<jwt> for browser EventSource SSE streams.
 */
@Component
public class CitizenJwtFilter extends OncePerRequestFilter {

    private final CitizenJwtService jwtService;

    public CitizenJwtFilter(CitizenJwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(request.getMethod()) || !isProtectedPath(path)) {
            chain.doFilter(request, response);
            return;
        }

        String token = extractToken(request);
        Map<String, Object> claims = jwtService.verifyToken(token);
        if (claims == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"Citizen JWT authentication required. Please sign in.\"}}");
            return;
        }

        request.setAttribute("citizenClaims", claims);
        chain.doFilter(request, response);
    }

    private boolean isProtectedPath(String path) {
        return path.startsWith("/api/orchestrate")
                || path.startsWith("/api/agents")
                || path.startsWith("/api/mcp")
                || path.startsWith("/api/profiles");
    }

    public static String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        String queryToken = request.getParameter("token");
        return (queryToken != null && !queryToken.isBlank()) ? queryToken.trim() : null;
    }
}
