package ai.samanvay.orchestrator.auth;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class CitizenAuthController {

    private final SamanvayDatabaseService db;
    private final CitizenJwtService jwtService;

    public CitizenAuthController(SamanvayDatabaseService db, CitizenJwtService jwtService) {
        this.db = db;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            return badRequest("Request body is required.");
        }
        String name = str(body.get("name"));
        String email = str(body.get("email")).toLowerCase();
        String password = body.get("password") instanceof String s ? s : "";
        String city = str(body.get("city"));
        String state = str(body.get("state"));
        String mobile = str(body.get("mobile"));

        if (name.isBlank() || email.isBlank() || !email.contains("@")) {
            return badRequest("Valid name and email are required.");
        }
        if (password.length() < 6) {
            return badRequest("Password must be at least 6 characters.");
        }
        if (db.findAccountByEmail(email) != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "error", Map.of("code", "EMAIL_EXISTS", "message", "An account with this email already exists.")));
        }

        String citizenId = "CIT-2026-" + (1000 + new Random().nextInt(9000));
        String salt = jwtService.generateSalt();
        String hash = jwtService.hashPassword(password, salt);

        db.saveAccount(citizenId, email, name, hash, salt);

        CitizenProfile profile = new CitizenProfile(
                citizenId,
                name,
                strOr(body.get("dob"), ""),
                strOr(body.get("gender"), ""),
                state.isBlank() ? "Tamil Nadu" : state,
                city.isBlank() ? "Chennai" : city,
                strOr(body.get("pincode"), ""),
                mobile,
                email,
                strOr(body.get("address"), ""),
                true
        );
        db.saveProfile(profile);

        String token = jwtService.generateToken(citizenId, name, email);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "success", true,
                "token", token,
                "expiresAt", Instant.now().plusSeconds(jwtService.getTtlSeconds()).toString(),
                "user", Map.of(
                        "citizenId", citizenId,
                        "name", name,
                        "email", email,
                        "role", "CITIZEN",
                        "city", profile.getCity(),
                        "state", profile.getState()
                )
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) Map<String, Object> body) {
        String email = body != null ? str(body.get("email")).toLowerCase() : "";
        String password = body != null && body.get("password") instanceof String s ? s : "";

        if (email.isBlank() || password.isBlank()) {
            return badRequest("Email and password are required.");
        }

        Map<String, Object> acct = db.findAccountByEmail(email);
        if (acct == null || !jwtService.verifyPassword(password, str(acct.get("salt")), str(acct.get("passwordHash")))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "error", Map.of("code", "INVALID_CREDENTIALS", "message", "Invalid email or password.")));
        }

        String citizenId = str(acct.get("citizenId"));
        String name = str(acct.get("name"));
        String token = jwtService.generateToken(citizenId, name, email);
        Map<String, Object> profile = db.getProfileById(citizenId);

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("citizenId", citizenId);
        user.put("name", name);
        user.put("email", email);
        user.put("role", "CITIZEN");
        if (profile != null) {
            user.put("city", profile.get("city"));
            user.put("state", profile.get("state"));
            user.put("mobile", profile.get("mobile"));
        }

        return ResponseEntity.ok(Map.of(
                "success", true,
                "token", token,
                "expiresAt", Instant.now().plusSeconds(jwtService.getTtlSeconds()).toString(),
                "user", user
        ));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        String token = CitizenJwtFilter.extractToken(request);
        Map<String, Object> claims = jwtService.verifyToken(token);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "error", Map.of("code", "UNAUTHORIZED", "message", "Invalid or expired JWT token.")));
        }
        String citizenId = String.valueOf(claims.get("citizenId"));
        Map<String, Object> profile = db.getProfileById(citizenId);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "authenticated", true,
                "user", Map.of(
                        "citizenId", citizenId,
                        "name", String.valueOf(claims.getOrDefault("name", "")),
                        "email", String.valueOf(claims.getOrDefault("email", "")),
                        "role", "CITIZEN",
                        "city", profile != null && profile.get("city") != null ? profile.get("city") : "",
                        "state", profile != null && profile.get("state") != null ? profile.get("state") : ""
                )
        ));
    }

    @PostMapping("/logout")
    public Map<String, Object> logout() {
        return Map.of("success", true);
    }

    private ResponseEntity<?> badRequest(String msg) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("success", false, "error", Map.of("code", "INVALID_INPUT", "message", msg)));
    }

    private String str(Object o) {
        return o instanceof String s ? s.trim() : "";
    }

    private String strOr(Object o, String fallback) {
        String s = str(o);
        return s.isEmpty() ? fallback : s;
    }
}
