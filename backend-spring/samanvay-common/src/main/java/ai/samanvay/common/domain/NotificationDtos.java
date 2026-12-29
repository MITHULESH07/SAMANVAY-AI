package ai.samanvay.common.domain;

import java.util.List;

/**
 * Safe citizen-facing notification DTOs for Phase 7.1.
 * Stable shape designed for seamless reuse by future Module 7.5 scoped SSE push.
 * Never exposes internal operator remarks, sensitive identity numbers, or admin metadata.
 */
public final class NotificationDtos {

    private NotificationDtos() {}

    public record NotificationDto(
            String id,
            String applicationId,
            String serviceCode,
            String notificationType,
            String message,
            String createdAt,
            String readAt
    ) {}

    public record NotificationPageResponse(
            boolean success,
            List<NotificationDto> notifications,
            long unreadCount,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}
}
