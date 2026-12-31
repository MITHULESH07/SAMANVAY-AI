package ai.samanvay.orchestrator.auth;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.security.*;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.RefreshTokenRecord;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService.UserAccountRecord;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/auth")
public class CitizenAuthController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9\\-\\s]{7,20}$");

    private final SamanvayDatabaseService db;
    private final CitizenJwtService jwtService;
    private final LoginRateLimiter rateLimiter;
    private final int maxFailedAttempts;
    private final long lockoutMinutes;
    private final Set<String> allowedOrigins;

    @Autowired
    public CitizenAuthController(
            SamanvayDatabaseService db,
            CitizenJwtService jwtService,
            LoginRateLimiter rateLimiter,
            @Value("${samanvay.auth.max-failed-attempts:${AUTH_MAX_FAILED_ATTEMPTS:5}}") int maxFailedAttempts,
            @Value("${samanvay.auth.lockout-minutes:${AUTH_LOCKOUT_MINUTES:15}}") long lockoutMinutes,
            @Value("${samanvay.auth.cors-allowed-origins:http://localhost:5173,http://127.0.0.1:5173,http://localhost:3001,http://127.0.0.1:3001}") String corsAllowedOrigins,
            Environment env) {
        this.db = db;
        this.jwtService = jwtService;
        this.rateLimiter = rateLimiter;
        this.maxFailedAttempts = Math.max(3, maxFailedAttempts);
        this.lockoutMinutes = Math.max(1, lockoutMinutes);
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        this.allowedOrigins = Collections.unmodifiableSet(new LinkedHashSet<>(
                TransportSecurityValidation.validateAndNormalizeCorsOrigins(
                        corsAllowedOrigins, profiles, "orchestrator-service")));
    }

    public CitizenAuthController(
            SamanvayDatabaseService db,
            CitizenJwtService jwtService,
            LoginRateLimiter rateLimiter,
            int maxFailedAttempts,
            long lockoutMinutes,
            String corsAllowedOrigins) {
        this(db, jwtService, rateLimiter, maxFailedAttempts, lockoutMinutes, corsAllowedOrigins, null);
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody(required = false) Map<String, Object> body,
                                      HttpServletRequest request,
                                      HttpServletResponse response) {
        if (body == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Request body is required.");
        }

        // Never allow Aadhaar, PAN, or Voter ID collection during ordinary account registration
        if (hasAnyNonBlank(body, "aadhaarNumber", "aadhaar", "panNumber", "pan", "epicNumber", "voterId")) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT",
                    "Government identity numbers (Aadhaar, PAN, Voter ID) must not be submitted during account registration.");
        }

        String fullName = firstNonBlank(body, "fullName", "name");
        String email = str(body.get("email")).toLowerCase();
        String phone = normalizePhone(firstNonBlank(body, "phone", "mobile"));
        String password = body.get("password") instanceof String s ? s : "";
        String city = strOr(body.get("city"), "Chennai");
        String state = strOr(body.get("state"), "Tamil Nadu");

        List<String> validationErrors = new ArrayList<>();
        if (fullName.isBlank() || fullName.length() < 2) {
            validationErrors.add("Full name is required (at least 2 characters).");
        }
        if (email.isBlank() || !EMAIL_PATTERN.matcher(email).matches()) {
            validationErrors.add("A valid email address is required.");
        }
        if (phone.isBlank() || !PHONE_PATTERN.matcher(phone).matches()) {
            validationErrors.add("A valid phone number is required.");
        }
        validationErrors.addAll(PasswordPolicy.validate(password));

        if (!validationErrors.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(AuthDtos.ApiErrorResponse.of("VALIDATION_ERROR", validationErrors.get(0), validationErrors));
        }

        if (db.findAccountByEmail(email) != null) {
            db.writeAuditLog(null, "REGISTER", "USER", null, "CONFLICT_EMAIL",
                    Map.of("email", SecurityConstants.maskIdentifier(email)));
            return error(HttpStatus.CONFLICT, "EMAIL_EXISTS", "An account with this email already exists.");
        }
        if (db.phoneExists(phone)) {
            db.writeAuditLog(null, "REGISTER", "USER", null, "CONFLICT_PHONE",
                    Map.of("phone", SecurityConstants.maskIdentifier(phone)));
            return error(HttpStatus.CONFLICT, "PHONE_EXISTS", "An account with this phone number already exists.");
        }

        String citizenId = "CIT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String bcryptHash = jwtService.hashPassword(password);
        // Self-registration ALWAYS assigns CITIZEN role only (never ADMIN/OPERATOR)
        Set<String> roles = Set.of(Role.CITIZEN.name());

        db.saveAccount(citizenId, email, phone, fullName, bcryptHash, "", "BCRYPT", roles);

        CitizenProfile profile = new CitizenProfile(
                citizenId, fullName,
                strOr(body.get("dob"), ""),
                strOr(body.get("gender"), ""),
                state, city,
                strOr(body.get("pincode"), ""),
                phone, email,
                strOr(body.get("address"), ""),
                true
        );
        db.saveProfile(profile);

        db.writeAuditLog(citizenId, "REGISTER", "USER", citizenId, "SUCCESS",
                Map.of("roles", List.of(Role.CITIZEN.name()), "ip", safeClientIp(request)));

        UserAccountRecord acct = db.findAccountById(citizenId);
        return issueTokenResponse(acct, HttpStatus.CREATED, response);
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) Map<String, Object> body,
                                   HttpServletRequest request,
                                   HttpServletResponse response) {
        String identifier = body != null ? firstNonBlank(body, "identifier", "email", "phone", "mobile", "username") : "";
        String password = body != null && body.get("password") instanceof String s ? s : "";

        if (identifier.isBlank() || password.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Email or phone and password are required.");
        }

        String ip = safeClientIp(request);
        String rateKey = ip + ":" + identifier.toLowerCase();
        if (!rateLimiter.allowRequest(ip) || !rateLimiter.allowRequest(rateKey)) {
            db.writeAuditLog(null, "LOGIN", "AUTH", null, "RATE_LIMITED",
                    Map.of("identifier", SecurityConstants.maskIdentifier(identifier), "ip", ip));
            return error(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many login attempts. Please wait a minute before trying again.");
        }

        UserAccountRecord acct = db.findAccountByEmailOrPhone(identifier);
        if (acct == null) {
            db.writeAuditLog(null, "LOGIN", "AUTH", null, "INVALID_CREDENTIALS",
                    Map.of("identifier", SecurityConstants.maskIdentifier(identifier), "ip", ip));
            return error(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials.");
        }

        if (acct.accountStatus() == AccountStatus.DISABLED) {
            db.writeAuditLog(acct.id(), "LOGIN", "AUTH", acct.id(), "ACCOUNT_DISABLED", Map.of("ip", ip));
            return error(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "This account has been disabled.");
        }

        if (acct.lockedUntil() != null && Instant.now().isBefore(acct.lockedUntil())) {
            db.writeAuditLog(acct.id(), "LOGIN", "AUTH", acct.id(), "ACCOUNT_LOCKED", Map.of("ip", ip));
            return error(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                    "Account is temporarily locked due to repeated failed attempts. Please try again later.");
        }

        if (!jwtService.verifyPassword(password, acct.passwordHash(), acct.legacySalt())) {
            db.recordLoginFailure(acct.id(), maxFailedAttempts, lockoutMinutes);
            db.writeAuditLog(acct.id(), "LOGIN", "AUTH", acct.id(), "INVALID_CREDENTIALS",
                    Map.of("ip", ip, "failedAttempts", acct.failedLoginAttempts() + 1));
            return error(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials.");
        }

        // Transparently upgrade legacy PBKDF2 hashes to BCrypt on successful authentication
        if (jwtService.needsRehashToBcrypt(acct.passwordHash())) {
            db.upgradePasswordToBcrypt(acct.id(), jwtService.hashPassword(password));
        }

        db.resetLoginFailures(acct.id());
        rateLimiter.reset(rateKey);

        db.writeAuditLog(acct.id(), "LOGIN", "AUTH", acct.id(), "SUCCESS",
                Map.of("roles", new ArrayList<>(acct.roles()), "ip", ip));

        return issueTokenResponse(acct, HttpStatus.OK, response);
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody(required = false) Map<String, Object> body,
                                     HttpServletRequest request,
                                     HttpServletResponse response) {
        if (hasRefreshCookie(request) && !isAllowedOriginForCookieEndpoint(request)) {
            db.writeAuditLog(null, "CSRF_BLOCKED", "REFRESH_TOKEN", null, "FORBIDDEN",
                    Map.of("endpoint", "/api/auth/refresh", "ip", safeClientIp(request)));
            return error(HttpStatus.FORBIDDEN, "CSRF_REJECTED",
                    "Cross-origin refresh request blocked.");
        }
        String rawRefresh = extractRefreshToken(request, body);
        if (rawRefresh == null || rawRefresh.isBlank()) {
            return error(HttpStatus.UNAUTHORIZED, "MISSING_REFRESH_TOKEN", "Refresh token is required.");
        }

        String tokenHash = jwtService.hashRefreshToken(rawRefresh);
        RefreshTokenRecord stored = db.findRefreshTokenByHash(tokenHash);
        if (stored == null) {
            clearRefreshCookie(response);
            return error(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Invalid or expired refresh token.");
        }

        // REUSE DETECTION: If a previously revoked refresh token is presented again,
        // assume compromise and revoke ALL active refresh tokens for this user.
        if (stored.revokedAt() != null) {
            int revokedCount = db.revokeAllUserRefreshTokens(stored.userId());
            clearRefreshCookie(response);
            db.writeAuditLog(stored.userId(), "REFRESH_TOKEN_REUSE_DETECTED", "REFRESH_TOKEN", stored.id(),
                    "COMPROMISE_MITIGATED", Map.of("revokedSessions", revokedCount, "ip", safeClientIp(request)));
            return error(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED",
                    "Refresh token reuse detected. All sessions have been revoked. Please sign in again.");
        }

        if (Instant.now().isAfter(stored.expiresAt())) {
            db.revokeRefreshToken(stored.id(), null);
            clearRefreshCookie(response);
            return error(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_EXPIRED", "Refresh token has expired. Please sign in again.");
        }

        UserAccountRecord acct = db.findAccountById(stored.userId());
        if (acct == null || acct.accountStatus() != AccountStatus.ACTIVE) {
            db.revokeRefreshToken(stored.id(), null);
            clearRefreshCookie(response);
            return error(HttpStatus.UNAUTHORIZED, "ACCOUNT_UNAVAILABLE", "Account is not active.");
        }

        // Rotate: create new refresh token, revoke old token pointing to new token id
        String newTokenId = "RT-" + UUID.randomUUID();
        String newRawRefresh = jwtService.generateRefreshToken();
        String newHash = jwtService.hashRefreshToken(newRawRefresh);
        Instant newExpiry = Instant.now().plusSeconds(jwtService.getRefreshTtlSeconds());

        db.storeRefreshToken(newTokenId, acct.id(), newHash, newExpiry);
        db.revokeRefreshToken(stored.id(), newTokenId);

        db.writeAuditLog(acct.id(), "TOKEN_REFRESH", "REFRESH_TOKEN", newTokenId, "SUCCESS",
                Map.of("rotatedFrom", stored.id()));

        return buildTokenResponseWithExistingRefresh(acct, newRawRefresh, HttpStatus.OK, response);
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestBody(required = false) Map<String, Object> body,
                                    HttpServletRequest request,
                                    HttpServletResponse response) {
        if (hasRefreshCookie(request) && !isAllowedOriginForCookieEndpoint(request)) {
            db.writeAuditLog(null, "CSRF_BLOCKED", "AUTH", null, "FORBIDDEN",
                    Map.of("endpoint", "/api/auth/logout", "ip", safeClientIp(request)));
            return error(HttpStatus.FORBIDDEN, "CSRF_REJECTED",
                    "Cross-origin logout request blocked.");
        }
        String rawRefresh = extractRefreshToken(request, body);
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        String actorId = principal != null ? principal.userId() : null;

        if (rawRefresh != null && !rawRefresh.isBlank()) {
            RefreshTokenRecord stored = db.findRefreshTokenByHash(jwtService.hashRefreshToken(rawRefresh));
            if (stored != null) {
                db.revokeRefreshToken(stored.id(), null);
                if (actorId == null) actorId = stored.userId();
            }
        }
        clearRefreshCookie(response);
        db.writeAuditLog(actorId, "LOGOUT", "AUTH", actorId, "SUCCESS", Map.of());
        return ResponseEntity.ok(Map.of("success", true, "message", "Signed out successfully."));
    }

    @PostMapping("/logout-all")
    public ResponseEntity<?> logoutAll(HttpServletResponse response) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        int revoked = db.revokeAllUserRefreshTokens(principal.userId());
        clearRefreshCookie(response);
        db.writeAuditLog(principal.userId(), "LOGOUT_ALL", "AUTH", principal.userId(), "SUCCESS",
                Map.of("revokedSessions", revoked));
        return ResponseEntity.ok(Map.of("success", true, "revokedSessions", revoked));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Invalid or expired JWT token.");
        }
        UserAccountRecord acct = db.findAccountById(principal.userId());
        if (acct == null || acct.accountStatus() != AccountStatus.ACTIVE) {
            return error(HttpStatus.UNAUTHORIZED, "ACCOUNT_UNAVAILABLE", "Account is not active.");
        }
        Map<String, Object> profile = db.getProfileById(acct.id());
        return ResponseEntity.ok(Map.of(
                "success", true,
                "authenticated", true,
                "user", toUserDto(acct, profile)
        ));
    }

    // ==================== ADMIN USER & AUDIT MANAGEMENT ====================

    @GetMapping("/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> listUsers() {
        List<AuthDtos.UserDto> users = db.listAllAccounts().stream()
                .map(acct -> toUserDto(acct, db.getProfileById(acct.id())))
                .toList();
        return ResponseEntity.ok(Map.of("success", true, "users", users));
    }

    @PutMapping("/admin/users/{userId}/roles")
    @PreAuthorize("hasRole('ADMIN')")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> updateUserRoles(@PathVariable String userId, @RequestBody Map<String, Object> body) {
        AuthPrincipal admin = CitizenJwtFilter.currentPrincipal();
        UserAccountRecord target = db.findAccountById(userId);
        if (target == null) {
            return error(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found.");
        }
        Object rawRoles = body.get("roles");
        Set<String> newRoles = new LinkedHashSet<>();
        if (rawRoles instanceof Collection<?> col) {
            for (Object r : col) {
                Role parsed = Role.fromString(String.valueOf(r));
                if (parsed != null) newRoles.add(parsed.name());
            }
        }
        if (newRoles.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_ROLES", "At least one valid role (CITIZEN, OPERATOR, ADMIN) is required.");
        }
        db.setUserRoles(userId, newRoles);
        db.writeAuditLog(admin != null ? admin.userId() : null, "ADMIN_UPDATE_ROLES", "USER", userId, "SUCCESS",
                Map.of("newRoles", new ArrayList<>(newRoles)));
        UserAccountRecord updated = db.findAccountById(userId);
        return ResponseEntity.ok(Map.of("success", true, "user", toUserDto(updated, db.getProfileById(userId))));
    }

    @PutMapping("/admin/users/{userId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> updateUserStatus(@PathVariable String userId, @RequestBody Map<String, Object> body) {
        AuthPrincipal admin = CitizenJwtFilter.currentPrincipal();
        UserAccountRecord target = db.findAccountById(userId);
        if (target == null) {
            return error(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found.");
        }
        String statusStr = str(body.get("status")).toUpperCase();
        AccountStatus status;
        try {
            status = AccountStatus.valueOf(statusStr);
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "Status must be ACTIVE, DISABLED, or LOCKED.");
        }
        db.updateAccountStatus(userId, status);
        if (status != AccountStatus.ACTIVE) {
            db.revokeAllUserRefreshTokens(userId);
        }
        db.writeAuditLog(admin != null ? admin.userId() : null, "ADMIN_UPDATE_STATUS", "USER", userId, "SUCCESS",
                Map.of("newStatus", status.name()));
        UserAccountRecord updated = db.findAccountById(userId);
        return ResponseEntity.ok(Map.of("success", true, "user", toUserDto(updated, db.getProfileById(userId))));
    }

    @GetMapping("/admin/audit-logs")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> listAuditLogs(@RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(Map.of("success", true, "logs", db.listAuditLogs(limit)));
    }

    // ==================== HELPERS ====================

    private ResponseEntity<AuthDtos.AuthTokenResponse> issueTokenResponse(UserAccountRecord acct,
                                                                          HttpStatus status,
                                                                          HttpServletResponse response) {
        String tokenId = "RT-" + UUID.randomUUID();
        String rawRefresh = jwtService.generateRefreshToken();
        String hash = jwtService.hashRefreshToken(rawRefresh);
        Instant expiresAt = Instant.now().plusSeconds(jwtService.getRefreshTtlSeconds());
        db.storeRefreshToken(tokenId, acct.id(), hash, expiresAt);
        return buildTokenResponseWithExistingRefresh(acct, rawRefresh, status, response);
    }

    private ResponseEntity<AuthDtos.AuthTokenResponse> buildTokenResponseWithExistingRefresh(
            UserAccountRecord acct, String rawRefresh, HttpStatus status, HttpServletResponse response) {
        String accessToken = jwtService.generateAccessToken(acct.id(), acct.email(), acct.fullName(), acct.roles());
        long ttl = jwtService.getTtlSeconds();
        String expIso = Instant.now().plusSeconds(ttl).toString();
        setRefreshCookie(response, rawRefresh);

        Map<String, Object> profile = db.getProfileById(acct.id());
        AuthDtos.AuthTokenResponse payload = new AuthDtos.AuthTokenResponse(
                true,
                "Bearer",
                accessToken,
                accessToken, // backward-compatibility alias for legacy clients
                rawRefresh,
                ttl,
                expIso,
                toUserDto(acct, profile)
        );
        return ResponseEntity.status(status).body(payload);
    }

    private void setRefreshCookie(HttpServletResponse response, String rawRefresh) {
        ResponseCookie cookie = ResponseCookie.from(SecurityConstants.REFRESH_COOKIE_NAME, rawRefresh)
                .httpOnly(true)
                .secure(jwtService.isCookieSecure())
                .sameSite("Lax")
                .path("/api/auth")
                .maxAge(Duration.ofSeconds(jwtService.getRefreshTtlSeconds()))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(SecurityConstants.REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(jwtService.isCookieSecure())
                .sameSite("Lax")
                .path("/api/auth")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private boolean hasRefreshCookie(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (Cookie c : request.getCookies()) {
            if (SecurityConstants.REFRESH_COOKIE_NAME.equals(c.getName())
                    && c.getValue() != null && !c.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Defense-in-depth CSRF check for cookie-authenticated endpoints (/refresh, /logout).
     * If a browser sends an Origin or Referer header, it MUST match our explicit allowlist.
     */
    private boolean isAllowedOriginForCookieEndpoint(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            return allowedOrigins.contains(origin.trim().replaceAll("/+$", ""));
        }
        String referer = request.getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(referer.trim());
                String refOrigin = uri.getScheme() + "://" + uri.getAuthority();
                return allowedOrigins.contains(refOrigin.replaceAll("/+$", ""));
            } catch (Exception e) {
                return false;
            }
        }
        // Non-browser clients (curl/API tests) omit Origin and Referer; browsers always send Origin on cross-site POST.
        return true;
    }

    private String extractRefreshToken(HttpServletRequest request, Map<String, Object> body) {
        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if (SecurityConstants.REFRESH_COOKIE_NAME.equals(c.getName())
                        && c.getValue() != null && !c.getValue().isBlank()) {
                    return c.getValue().trim();
                }
            }
        }
        if (body != null && body.get("refreshToken") instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return null;
    }

    private AuthDtos.UserDto toUserDto(UserAccountRecord acct, Map<String, Object> profile) {
        String primaryRole = acct.roles().contains(Role.ADMIN.name()) ? Role.ADMIN.name()
                : (acct.roles().contains(Role.OPERATOR.name()) ? Role.OPERATOR.name() : Role.CITIZEN.name());
        return new AuthDtos.UserDto(
                acct.id(),
                acct.id(),
                acct.fullName(),
                acct.fullName(),
                acct.email(),
                acct.phone() != null ? acct.phone() : "",
                acct.accountStatus().name(),
                acct.roles(),
                primaryRole,
                profile != null && profile.get("city") != null ? String.valueOf(profile.get("city")) : "",
                profile != null && profile.get("state") != null ? String.valueOf(profile.get("state")) : "",
                acct.createdAt(),
                acct.updatedAt()
        );
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(AuthDtos.ApiErrorResponse.of(code, message));
    }

    private boolean hasAnyNonBlank(Map<String, Object> body, String... keys) {
        for (String k : keys) {
            if (!str(body.get(k)).isBlank()) return true;
        }
        return false;
    }

    private String firstNonBlank(Map<String, Object> body, String... keys) {
        for (String k : keys) {
            String v = str(body.get(k));
            if (!v.isBlank()) return v;
        }
        return "";
    }

    private String normalizePhone(String phone) {
        return phone == null ? "" : phone.trim().replaceAll("\\s+", "");
    }

    private String safeClientIp(HttpServletRequest request) {
        String addr = request.getRemoteAddr();
        return addr != null ? addr : "unknown";
    }

    private String str(Object o) {
        return o instanceof String s ? s.trim() : "";
    }

    private String strOr(Object o, String fallback) {
        String s = str(o);
        return s.isEmpty() ? fallback : s;
    }
}
