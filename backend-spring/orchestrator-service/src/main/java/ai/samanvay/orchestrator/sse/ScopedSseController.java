package ai.samanvay.orchestrator.sse;

import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.sse.ScopedSseService.Scope;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Phase 7.5 — Secure Authorization-Scoped SSE endpoints.
 * Authentication is strictly Authorization: Bearer <JWT> (never query-param tokens!).
 */
@RestController
public class ScopedSseController {

    private final ScopedSseService sseService;

    public ScopedSseController(ScopedSseService sseService) {
        this.sseService = sseService;
    }

    @GetMapping(value = "/api/events/citizen", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object streamCitizenEvents(@RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        if (!p.roles().contains("CITIZEN")) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Citizen role required.");
        }
        return open(p, Scope.CITIZEN, lastEventId);
    }

    @GetMapping(value = "/api/events/operator", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object streamOperatorEvents(@RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        if (!p.isOperator()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator role required.");
        }
        return open(p, Scope.OPERATOR, lastEventId);
    }

    @GetMapping(value = "/api/events/admin", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object streamAdminEvents(@RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        if (!p.isAdmin()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Administrator role required.");
        }
        return open(p, Scope.ADMIN, lastEventId);
    }

    private Object open(AuthPrincipal p, Scope scope, String lastEventId) {
        try {
            return sseService.openStream(p, scope, lastEventId);
        } catch (ScopedSseService.TooManyConnectionsException e) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "STREAM_LIMIT_REACHED", e.getMessage());
        }
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> error(HttpStatus status, String code, String msg) {
        return ResponseEntity.status(status).body(AuthDtos.ApiErrorResponse.of(code, msg));
    }
}
