-- Phase 7.4: Configurable Operational SLA Policies & Analytics Indexes (idempotent, preserves V1-V6).
-- NOTE: These are SAMANVAY AI internal operational targets, NOT official government processing timelines.

CREATE TABLE IF NOT EXISTS sla_policies (
    id                       VARCHAR(64) PRIMARY KEY,
    service_code             VARCHAR(32) NOT NULL CHECK (service_code IN ('AADHAAR', 'PAN', 'VOTER_ID')),
    stage                    VARCHAR(48) NOT NULL CHECK (stage IN ('SUBMITTED', 'UNDER_VERIFICATION', 'ADDITIONAL_INFO_REQUIRED', 'PLATFORM_TOTAL')),
    target_hours             INT NOT NULL CHECK (target_hours > 0),
    warning_threshold_pct    INT NOT NULL DEFAULT 80 CHECK (warning_threshold_pct BETWEEN 1 AND 99),
    pause_on_additional_info BOOLEAN NOT NULL DEFAULT TRUE,
    active                   BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by               VARCHAR(128),
    created_at               TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at               TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE (service_code, stage)
);

CREATE INDEX IF NOT EXISTS idx_sla_policies_active
    ON sla_policies (service_code, active);

CREATE INDEX IF NOT EXISTS idx_app_records_operator_status
    ON application_records (assigned_operator_id, application_status);

CREATE INDEX IF NOT EXISTS idx_app_status_history_status_time
    ON application_status_history (application_id, new_status, changed_at);

-- Seed reasonable initial operational development defaults (idempotent)
INSERT INTO sla_policies (id, service_code, stage, target_hours, warning_threshold_pct, pause_on_additional_info, active, updated_by)
VALUES
    ('SLA-AADHAAR-SUBMITTED',  'AADHAAR',  'SUBMITTED',          24, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-AADHAAR-VERIFY',     'AADHAAR',  'UNDER_VERIFICATION', 48, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-AADHAAR-TOTAL',      'AADHAAR',  'PLATFORM_TOTAL',     72, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-PAN-SUBMITTED',      'PAN',      'SUBMITTED',          24, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-PAN-VERIFY',         'PAN',      'UNDER_VERIFICATION', 72, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-PAN-TOTAL',          'PAN',      'PLATFORM_TOTAL',     96, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-VOTER-SUBMITTED',    'VOTER_ID', 'SUBMITTED',          24, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-VOTER-VERIFY',       'VOTER_ID', 'UNDER_VERIFICATION', 72, 80, TRUE, TRUE, 'SYSTEM'),
    ('SLA-VOTER-TOTAL',        'VOTER_ID', 'PLATFORM_TOTAL',     96, 80, TRUE, TRUE, 'SYSTEM')
ON CONFLICT (service_code, stage) DO NOTHING;
