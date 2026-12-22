package ai.samanvay.orchestrator.controller;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
public class ProfileController {

    private final SamanvayDatabaseService db;

    public ProfileController(SamanvayDatabaseService db) {
        this.db = db;
    }

    // ==================== USER API ====================

    @GetMapping("/api/profiles")
    public List<Map<String, Object>> listProfiles() {
        return db.listProfiles();
    }

    @GetMapping("/api/profiles/{citizenId}")
    public ResponseEntity<?> getProfile(@PathVariable String citizenId) {
        Map<String, Object> p = db.getProfileById(citizenId);
        if (p == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", Map.of("code", "NOT_FOUND", "message", "Profile not found")));
        }
        return ResponseEntity.ok(p);
    }

    @PostMapping("/api/profiles")
    public ResponseEntity<?> createOrUpdateProfile(@RequestBody Map<String, Object> body) {
        CitizenProfile profile = CitizenProfile.resolveActiveCitizen(body);
        if (body.get("id") instanceof String s && !s.isBlank()) {
            profile.setId(s);
        }
        db.saveProfile(profile);
        return ResponseEntity.ok(Map.of("success", true, "profile", db.getProfileById(profile.getId())));
    }

    @PutMapping("/api/profiles/{citizenId}")
    public ResponseEntity<?> updateProfile(@PathVariable String citizenId, @RequestBody Map<String, Object> body) {
        Map<String, Object> merged = new LinkedHashMap<>(body != null ? body : Map.of());
        merged.put("citizenId", citizenId);
        CitizenProfile profile = CitizenProfile.resolveActiveCitizen(merged);
        profile.setId(citizenId);
        db.saveProfile(profile);
        return ResponseEntity.ok(Map.of("success", true, "profile", db.getProfileById(citizenId)));
    }

    @GetMapping("/api/profiles/{citizenId}/states")
    public List<Map<String, Object>> getUserStates(@PathVariable String citizenId) {
        return db.getWorkflowStatesByCitizen(citizenId);
    }

    // ==================== INTERNAL ADMIN ENDPOINTS ====================

    @GetMapping("/internal/profiles")
    public List<Map<String, Object>> internalProfiles() {
        return db.listProfiles();
    }

    @GetMapping("/internal/states")
    public List<Map<String, Object>> internalStates() {
        return db.loadAllWorkflowStates(500);
    }

    @GetMapping("/internal/db/stats")
    public Map<String, Object> internalDbStats() {
        return db.getStats();
    }
}
