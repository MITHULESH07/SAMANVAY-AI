package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.NotificationDtos.NotificationDto;
import ai.samanvay.common.domain.NotificationDtos.NotificationPageResponse;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Citizen-only Notification APIs (Phase 7.1).
 * Identity is strictly derived from the verified JWT principal — never from request parameters.
 */
@RestController
public class NotificationController {

    private final NotificationRepository notificationRepo;

    public NotificationController(NotificationRepository notificationRepo) {
        this.notificationRepo = notificationRepo;
    }

    @GetMapping("/api/notifications")
    public ResponseEntity<?> listNotifications(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "false") boolean unreadOnly) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return citizenRequiredOrUnauthorized();

        NotificationPageResponse res = notificationRepo.listForUser(p.userId(), page, size, unreadOnly);
        return ResponseEntity.ok(res);
    }

    @PostMapping("/api/notifications/{id}/read")
    public ResponseEntity<?> markNotificationRead(@PathVariable String id) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return citizenRequiredOrUnauthorized();

        NotificationDto updated = notificationRepo.markRead(id, p.userId());
        if (updated == null) {
            // Return 404 without revealing whether another citizen's notification exists
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Notification not found."));
        }
        return ResponseEntity.ok(Map.of("success", true, "notification", updated));
    }

    private AuthPrincipal requireCitizen() {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return null;
        return p.roles().contains("CITIZEN") ? p : null;
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> citizenRequiredOrUnauthorized() {
        if (CitizenJwtFilter.currentPrincipal() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Citizen role required to access personal notifications."));
    }
}
