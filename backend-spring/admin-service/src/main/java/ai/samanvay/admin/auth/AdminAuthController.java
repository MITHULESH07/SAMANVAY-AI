package ai.samanvay.admin.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AdminAuthService authService;

    public AdminAuthController(AdminAuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) Map<String, Object> body) {
        String username = body != null && body.get("username") instanceof String s ? s : "admin";
        String password = body != null && body.get("password") instanceof String s ? s : "";
        AdminAuthService.Session session = authService.login(username, password);
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "error", Map.of("code", "INVALID_CREDENTIALS", "message", "Invalid admin password.")));
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "token", session.token(),
                "username", session.username(),
                "expiresAt", session.expiresAt().toString()
        ));
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        String token = AdminAuthFilter.extractToken(request);
        authService.logout(token);
        return Map.of("success", true);
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        String token = AdminAuthFilter.extractToken(request);
        AdminAuthService.Session session = authService.validate(token);
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "error", Map.of("code", "UNAUTHORIZED", "message", "Session expired or invalid.")));
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "authenticated", true,
                "username", session.username(),
                "expiresAt", session.expiresAt().toString()
        ));
    }
}
