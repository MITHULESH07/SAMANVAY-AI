-- SAMANVAY AI Module 3: Post-QA Remediation
-- Adds:
--   1. Primary address flag on citizen_addresses
--   2. Operator assignment & additional-info tracking on application_records
--   3. Service-specific operator_service_assignments table (separate from platform roles)
-- Safe to run idempotently against PostgreSQL / Supabase.

-- 1. Citizen address primary indicator
ALTER TABLE citizen_addresses
    ADD COLUMN IF NOT EXISTS is_primary BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_citizen_addresses_primary
    ON citizen_addresses (citizen_profile_id, is_primary)
    WHERE is_primary = TRUE;

-- 2. Operator assignment & additional-info request fields on application_records
ALTER TABLE application_records
    ADD COLUMN IF NOT EXISTS assigned_operator_id VARCHAR(128) REFERENCES user_accounts(citizen_id) ON DELETE SET NULL;

ALTER TABLE application_records
    ADD COLUMN IF NOT EXISTS additional_info_request TEXT;

CREATE INDEX IF NOT EXISTS idx_application_records_operator
    ON application_records (assigned_operator_id)
    WHERE assigned_operator_id IS NOT NULL;

-- 3. Service-specific operator assignments (AADHAAR, PAN, VOTER_ID)
-- Platform roles remain strictly CITIZEN, OPERATOR, ADMIN.
CREATE TABLE IF NOT EXISTS operator_service_assignments (
    id                  VARCHAR(64) PRIMARY KEY,
    operator_id         VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    service_code        VARCHAR(32) NOT NULL
        CHECK (service_code IN ('AADHAAR', 'PAN', 'VOTER_ID')),
    permissions         TEXT NOT NULL DEFAULT 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS,UPDATE_STATUS,REQUEST_INFORMATION',
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    assigned_by         VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id),
    assigned_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    deactivated_at      TIMESTAMP WITH TIME ZONE,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

-- Prevent duplicate active assignments for the same operator + service
CREATE UNIQUE INDEX IF NOT EXISTS idx_operator_service_active_unique
    ON operator_service_assignments (operator_id, service_code)
    WHERE active = TRUE;

CREATE INDEX IF NOT EXISTS idx_operator_assignments_operator
    ON operator_service_assignments (operator_id);

CREATE INDEX IF NOT EXISTS idx_operator_assignments_service
    ON operator_service_assignments (service_code, active);
