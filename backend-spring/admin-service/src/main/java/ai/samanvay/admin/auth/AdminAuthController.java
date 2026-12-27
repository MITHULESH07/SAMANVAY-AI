package ai.samanvay.admin.auth;

import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AdminAuthService authService;

    public AdminAuthController(AdminAuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> login(@RequestBody(required = false) Map<String, Object> body) {
        String identifier = body != null
                ? (body.get("email") instanceof String e && !e.isBlank() ? e.trim()
                : (body.get("username") instanceof String u ? u.trim() : ""))
                : "";
        String password = body != null && body.get("password") instanceof String s ? s : "";

        if (identifier.isBlank() || password.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(AuthDtos.ApiErrorResponse.of("INVALID_INPUT", "Email/username and password are required."));
        }

        Map<String, Object> loginRes = authService.delegateLogin(identifier, password);
        if (loginRes == null || !Boolean.TRUE.equals(loginRes.get("success"))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("INVALID_CREDENTIALS", "Invalid credentials."));
        }

        String accessToken = String.valueOf(loginRes.getOrDefault("accessToken", loginRes.getOrDefault("token", "")));
        AuthPrincipal principal = authService.verify(accessToken);
        if (principal == null || (!principal.isAdmin() && !principal.isOperator())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Admin or operator privileges are required."));
        }

        Map<String, Object> out = new LinkedHashMap<>(loginRes);
        out.put("username", principal.email().isBlank() ? principal.fullName() : principal.email());
        out.put("roles", new ArrayList<>(principal.roles()));
        return ResponseEntity.ok(out);
    }

    @PostMapping("/logout")
    public Map<String, Object> logout() {
        return Map.of("success", true, "message", "Signed out.");
    }

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        AuthPrincipal principal = AdminAuthFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Session expired or invalid."));
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "authenticated", true,
                "userId", principal.userId(),
                "username", principal.email().isBlank() ? principal.fullName() : principal.email(),
                "email", principal.email(),
                "roles", new ArrayList<>(principal.roles()),
                "role", principal.primaryRole()
        ));
    }
}
