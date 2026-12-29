package ai.samanvay.common.domain;

/**
 * Minimal event DTO for Phase 7.5 — Secure Scoped Real-Time SSE.
 * Intentionally excludes raw identity numbers, tokens, passwords, internal remarks,
 * and uploaded document contents. Clients fetch authoritative details via REST APIs.
 */
public record SseEventDto(
        String id,
        String eventType,
        String resourceId,
        String resourceType,
        String serviceCode,
        String occurredAt,
        String summary
) {}
