package ai.samanvay.orchestrator.controller;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
public class ProfileController {

    private final SamanvayDatabaseService db;

    public ProfileController(SamanvayDatabaseService db) {
        this.db = db;
    }

    // ==================== USER API (OWNERSHIP ENFORCED) ====================

    @GetMapping("/api/profiles")
    public ResponseEntity<?> listProfiles() {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        // ADMIN/OPERATOR may view permitted profiles for operational review;
        // CITIZEN only ever sees their own profile.
        if (principal.isAdmin() || principal.isOperator()) {
            return ResponseEntity.ok(db.listProfiles());
        }
        Map<String, Object> own = db.getProfileById(principal.userId());
        return ResponseEntity.ok(own != null ? List.of(own) : List.of());
    }

    @GetMapping("/api/profiles/{citizenId}")
    public ResponseEntity<?> getProfile(@PathVariable String citizenId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        if (!principal.isOwner(citizenId) && !principal.isAdmin() && !principal.isOperator()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "You are not authorized to access this citizen's profile."));
        }
        Map<String, Object> p = db.getProfileById(citizenId);
        if (p == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Profile not found"));
        }
        return ResponseEntity.ok(p);
    }

    @PostMapping("/api/profiles")
    public ResponseEntity<?> createOrUpdateProfile(@RequestBody Map<String, Object> body) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        // Reject attempts to overwrite another citizen's profile via request body
        String suppliedId = body != null && body.get("citizenId") instanceof String s ? s.trim()
                : (body != null && body.get("id") instanceof String s2 ? s2.trim() : "");
        if (!suppliedId.isEmpty() && !principal.isOwner(suppliedId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Cannot modify another citizen's profile."));
        }
        Map<String, Object> safeBody = new LinkedHashMap<>(body != null ? body : Map.of());
        safeBody.put("citizenId", principal.userId());
        CitizenProfile profile = CitizenProfile.resolveActiveCitizen(safeBody);
        profile.setId(principal.userId());
        db.saveProfile(profile);
        return ResponseEntity.ok(Map.of("success", true, "profile", db.getProfileById(principal.userId())));
    }

    @PutMapping("/api/profiles/{citizenId}")
    public ResponseEntity<?> updateProfile(@PathVariable String citizenId, @RequestBody Map<String, Object> body) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        // Strictly owner-only: even ADMIN/OPERATOR cannot arbitrarily modify citizen identity info
        if (!principal.isOwner(citizenId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Only the owning citizen may modify their profile."));
        }
        Map<String, Object> merged = new LinkedHashMap<>(body != null ? body : Map.of());
        merged.put("citizenId", principal.userId());
        CitizenProfile profile = CitizenProfile.resolveActiveCitizen(merged);
        profile.setId(principal.userId());
        db.saveProfile(profile);
        return ResponseEntity.ok(Map.of("success", true, "profile", db.getProfileById(principal.userId())));
    }

    @GetMapping("/api/profiles/{citizenId}/states")
    public ResponseEntity<?> getUserStates(@PathVariable String citizenId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        if (!principal.isOwner(citizenId) && !principal.isAdmin() && !principal.isOperator()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "You are not authorized to access this citizen's history."));
        }
        return ResponseEntity.ok(db.getWorkflowStatesByCitizen(citizenId));
    }

    // ==================== INTERNAL ADMIN ENDPOINTS (ROLE_INTERNAL) ====================

    @GetMapping("/internal/profiles")
    @PreAuthorize("hasRole('INTERNAL')")
    public List<Map<String, Object>> internalProfiles() {
        return db.listProfiles();
    }

    @GetMapping("/internal/states")
    @PreAuthorize("hasRole('INTERNAL')")
    public List<Map<String, Object>> internalStates() {
        return db.loadAllWorkflowStates(500);
    }

    @GetMapping("/internal/db/stats")
    @PreAuthorize("hasRole('INTERNAL')")
    public Map<String, Object> internalDbStats() {
        return db.getStats();
    }
}
