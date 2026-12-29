-- Phase 7.5: Deterministic cursor indexes for Scoped Real-Time SSE (idempotent, preserves V1-V7).

CREATE INDEX IF NOT EXISTS idx_exec_events_cursor
    ON application_execution_events (occurred_at ASC, id ASC);

CREATE INDEX IF NOT EXISTS idx_notifications_user_cursor
    ON notifications (user_id, created_at ASC, id ASC);
