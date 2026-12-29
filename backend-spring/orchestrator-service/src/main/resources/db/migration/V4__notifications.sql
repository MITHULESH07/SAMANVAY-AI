-- SAMANVAY AI Phase 7.1: Citizen Notifications
-- Safe to run idempotently against PostgreSQL / Supabase.
-- Stores ONLY safe citizen-facing notification messages (never internal remarks or raw ID numbers).

CREATE TABLE IF NOT EXISTS notifications (
    id                VARCHAR(64) PRIMARY KEY,
    user_id           VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    application_id    VARCHAR(64) NOT NULL REFERENCES application_records(id) ON DELETE CASCADE,
    service_code      VARCHAR(32) NOT NULL
        CHECK (service_code IN ('AADHAAR', 'PAN', 'VOTER_ID')),
    notification_type VARCHAR(48) NOT NULL
        CHECK (notification_type IN ('ADDITIONAL_INFO_REQUIRED', 'APPROVED', 'REJECTED')),
    message           TEXT NOT NULL,
    idempotency_key   VARCHAR(192) UNIQUE NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    read_at           TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_notifications_user_created
    ON notifications (user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_notifications_user_unread
    ON notifications (user_id, created_at DESC, id DESC)
    WHERE read_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_notifications_application
    ON notifications (application_id);
