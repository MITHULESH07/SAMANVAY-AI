-- SAMANVAY AI Phase 7.3: AI Workspace to Structured Application Bridge
-- Persists citizen-scoped confirmation idempotency & links workflow_states -> service_requests.
-- Safe to run idempotently against PostgreSQL / Supabase.

CREATE TABLE IF NOT EXISTS workflow_confirmations (
    id                     VARCHAR(64) PRIMARY KEY,
    workflow_id            VARCHAR(128) UNIQUE NOT NULL REFERENCES workflow_states(request_id) ON DELETE CASCADE,
    citizen_id             VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    idempotency_key        VARCHAR(192) NOT NULL,
    payload_hash           VARCHAR(64) NOT NULL,
    selected_services_json TEXT NOT NULL,
    bridge_status          VARCHAR(48) NOT NULL DEFAULT 'APPLICATIONS_CREATED'
        CHECK (bridge_status IN ('PLAN_GENERATED', 'AWAITING_CITIZEN_CONFIRMATION', 'CONFIRMED', 'APPLICATIONS_CREATED')),
    service_request_id     VARCHAR(64) UNIQUE NOT NULL REFERENCES service_requests(id) ON DELETE CASCADE,
    created_at             TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE (citizen_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_workflow_confirmations_citizen
    ON workflow_confirmations (citizen_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_workflow_confirmations_workflow
    ON workflow_confirmations (workflow_id);
