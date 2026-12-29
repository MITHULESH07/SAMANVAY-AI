package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.NotificationDtos.NotificationDto;
import ai.samanvay.common.domain.NotificationDtos.NotificationPageResponse;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.stereotype.Repository;

import java.sql.*;
import java.util.*;

/**
 * PostgreSQL repository for citizen-scoped notifications (Phase 7.1).
 * Every read and mark-as-read query predicates directly on user_id = authenticated citizen ID.
 */
@Repository
public class NotificationRepository {

    public static final int MAX_PAGE_SIZE = 50;

    private final SamanvayDatabaseService db;

    public NotificationRepository(SamanvayDatabaseService db) {
        this.db = db;
    }

    /**
     * Inserts a notification on an existing transactional JDBC connection.
     * Idempotent via UNIQUE(idempotency_key) — duplicate retries do not create duplicate rows.
     */
    public static void insertInTransaction(
            Connection conn,
            String userId,
            String applicationId,
            String serviceCode,
            String notificationType,
            String safeMessage,
            String idempotencyKey) throws SQLException {
        String sql = """
                INSERT INTO notifications (id, user_id, application_id, service_code, notification_type, message, idempotency_key, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                ON CONFLICT (idempotency_key) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "NTF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, userId);
            ps.setString(3, applicationId);
            ps.setString(4, serviceCode.toUpperCase());
            ps.setString(5, notificationType.toUpperCase());
            ps.setString(6, safeMessage);
            ps.setString(7, idempotencyKey);
            ps.executeUpdate();
        }
    }

    /**
     * Fetches paginated notifications scoped strictly to userId, plus unreadCount and totalElements
     * without N+1 queries. Deterministic ordering: created_at DESC, id DESC.
     */
    public NotificationPageResponse listForUser(String userId, int page, int size, boolean unreadOnly) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        int offset = safePage * safeSize;

        String whereFilter = unreadOnly
                ? "WHERE user_id = ? AND read_at IS NULL"
                : "WHERE user_id = ?";

        String listSql = "SELECT id, application_id, service_code, notification_type, message, created_at, read_at "
                + "FROM notifications " + whereFilter
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?";

        String countsSql = """
                SELECT
                    COUNT(*) AS total_all,
                    COUNT(*) FILTER (WHERE read_at IS NULL) AS unread_count
                FROM notifications
                WHERE user_id = ?
                """;

        List<NotificationDto> items = new ArrayList<>();
        long totalAll = 0L;
        long unreadCount = 0L;

        try (Connection conn = db.openConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(countsSql)) {
                ps.setString(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        totalAll = rs.getLong("total_all");
                        unreadCount = rs.getLong("unread_count");
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(listSql)) {
                ps.setString(1, userId);
                ps.setInt(2, safeSize);
                ps.setInt(3, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Timestamp created = rs.getTimestamp("created_at");
                        Timestamp read = rs.getTimestamp("read_at");
                        items.add(new NotificationDto(
                                rs.getString("id"),
                                rs.getString("application_id"),
                                rs.getString("service_code"),
                                rs.getString("notification_type"),
                                rs.getString("message"),
                                created != null ? created.toInstant().toString() : null,
                                read != null ? read.toInstant().toString() : null
                        ));
                    }
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list notifications: " + e.getMessage(), e);
        }

        long totalElements = unreadOnly ? unreadCount : totalAll;
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
        return new NotificationPageResponse(true, items, unreadCount, safePage, safeSize, totalElements, totalPages);
    }

    /**
     * Marks a notification as read ONLY if it belongs to userId.
     * Idempotent: preserves the original read_at timestamp on repeat calls.
     * Returns null if not found or owned by another user (does not disclose existence).
     */
    public NotificationDto markRead(String notificationId, String userId) {
        String updateSql = """
                UPDATE notifications
                SET read_at = COALESCE(read_at, NOW())
                WHERE id = ? AND user_id = ?
                RETURNING id, application_id, service_code, notification_type, message, created_at, read_at
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(updateSql)) {
            ps.setString(1, notificationId);
            ps.setString(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Timestamp created = rs.getTimestamp("created_at");
                Timestamp read = rs.getTimestamp("read_at");
                return new NotificationDto(
                        rs.getString("id"),
                        rs.getString("application_id"),
                        rs.getString("service_code"),
                        rs.getString("notification_type"),
                        rs.getString("message"),
                        created != null ? created.toInstant().toString() : null,
                        read != null ? read.toInstant().toString() : null
                );
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to mark notification read: " + e.getMessage(), e);
        }
    }
}
