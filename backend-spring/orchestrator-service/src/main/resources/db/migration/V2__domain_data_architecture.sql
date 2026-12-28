-- SAMANVAY AI Module 2: Normalized Domain Data Architecture
-- Adds citizen profiles, addresses, masked identity records, parent service requests,
-- independent service operations, application records, immutable status history,
-- document metadata, application-document links, consent records, and execution events.
-- Preserves all Module 1 tables (user_accounts, roles, user_roles, refresh_tokens, audit_logs).
-- Safe to run idempotently against PostgreSQL / Supabase.

-- 1. CitizenProfile (1:1 with Module 1 user_accounts)
CREATE TABLE IF NOT EXISTS citizen_profiles (
    id                        VARCHAR(64) PRIMARY KEY,
    user_id                   VARCHAR(128) UNIQUE NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    full_name                 VARCHAR(255) NOT NULL,
    date_of_birth             VARCHAR(32),
    email                     VARCHAR(255) NOT NULL,
    phone                     VARCHAR(32),
    profile_completion_status VARCHAR(32) NOT NULL DEFAULT 'INCOMPLETE'
        CHECK (profile_completion_status IN ('INCOMPLETE', 'BASIC', 'COMPLETE')),
    created_at                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    version                   INT NOT NULL DEFAULT 1
);

CREATE INDEX IF NOT EXISTS idx_citizen_profiles_user ON citizen_profiles (user_id);

-- 2. CitizenAddress (supports address updates without overwriting historical applications)
CREATE TABLE IF NOT EXISTS citizen_addresses (
    id                  VARCHAR(64) PRIMARY KEY,
    citizen_profile_id  VARCHAR(64) NOT NULL REFERENCES citizen_profiles(id) ON DELETE CASCADE,
    address_line        TEXT NOT NULL,
    city                VARCHAR(128) NOT NULL,
    district            VARCHAR(128),
    state               VARCHAR(128) NOT NULL,
    postal_code         VARCHAR(20) NOT NULL,
    country             VARCHAR(64) NOT NULL DEFAULT 'India',
    address_type        VARCHAR(32) NOT NULL DEFAULT 'CURRENT'
        CHECK (address_type IN ('CURRENT', 'PERMANENT', 'PREVIOUS', 'CORRESPONDENCE')),
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_status IN ('UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED')),
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_citizen_addresses_profile ON citizen_addresses (citizen_profile_id);

-- 3. CitizenIdentityRecord (masked synthetic identifiers ONLY — never plaintext ID numbers)
CREATE TABLE IF NOT EXISTS citizen_identity_records (
    id                  VARCHAR(64) PRIMARY KEY,
    citizen_id          VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    identity_type       VARCHAR(32) NOT NULL,
    masked_identifier   VARCHAR(64) NOT NULL,
    verification_state  VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_state IN ('UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED')),
    issuing_service     VARCHAR(64) NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE (citizen_id, identity_type)
);

CREATE INDEX IF NOT EXISTS idx_identity_records_citizen ON citizen_identity_records (citizen_id);

-- 4. ServiceRequest (parent request initiated by a citizen — can own N operations)
CREATE TABLE IF NOT EXISTS service_requests (
    id                 VARCHAR(64) PRIMARY KEY,
    request_reference  VARCHAR(64) UNIQUE NOT NULL,
    citizen_id         VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    request_type       VARCHAR(64) NOT NULL,
    description        TEXT NOT NULL,
    source             VARCHAR(32) NOT NULL DEFAULT 'WEB'
        CHECK (source IN ('CHAT', 'WEB', 'ADMIN')),
    overall_status     VARCHAR(32) NOT NULL DEFAULT 'CREATED'
        CHECK (overall_status IN ('CREATED', 'IN_PROGRESS', 'PARTIALLY_COMPLETED', 'COMPLETED', 'FAILED', 'CANCELLED')),
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    completed_at       TIMESTAMP WITH TIME ZONE,
    version            INT NOT NULL DEFAULT 1
);

CREATE INDEX IF NOT EXISTS idx_service_requests_citizen ON service_requests (citizen_id);
CREATE INDEX IF NOT EXISTS idx_service_requests_status ON service_requests (overall_status);
CREATE INDEX IF NOT EXISTS idx_service_requests_created ON service_requests (created_at DESC);

-- 5. ServiceOperation (independent operation per government service under a parent request)
CREATE TABLE IF NOT EXISTS service_operations (
    id                  VARCHAR(64) PRIMARY KEY,
    operation_reference VARCHAR(64) UNIQUE NOT NULL,
    service_request_id  VARCHAR(64) NOT NULL REFERENCES service_requests(id) ON DELETE CASCADE,
    service_code        VARCHAR(64) NOT NULL,
    operation_type      VARCHAR(64) NOT NULL,
    operation_status    VARCHAR(32) NOT NULL DEFAULT 'CREATED'
        CHECK (operation_status IN (
            'CREATED', 'VALIDATING', 'VALIDATION_FAILED', 'READY_FOR_SUBMISSION',
            'SUBMISSION_RECORDED', 'UNDER_VERIFICATION', 'ADDITIONAL_INFO_REQUIRED',
            'APPROVED', 'REJECTED', 'FAILED', 'CANCELLED'
        )),
    requested_data      TEXT,
    validated_data      TEXT,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    completed_at        TIMESTAMP WITH TIME ZONE,
    version             INT NOT NULL DEFAULT 1
);

CREATE INDEX IF NOT EXISTS idx_service_operations_request ON service_operations (service_request_id);
CREATE INDEX IF NOT EXISTS idx_service_operations_service ON service_operations (service_code);
CREATE INDEX IF NOT EXISTS idx_service_operations_status ON service_operations (operation_status);

-- 6. ApplicationRecord (independent internal application record per operation)
CREATE TABLE IF NOT EXISTS application_records (
    id                        VARCHAR(64) PRIMARY KEY,
    application_reference     VARCHAR(64) UNIQUE NOT NULL,
    service_operation_id      VARCHAR(64) UNIQUE NOT NULL REFERENCES service_operations(id) ON DELETE CASCADE,
    service_code              VARCHAR(64) NOT NULL,
    external_portal_reference VARCHAR(128),
    application_status        VARCHAR(32) NOT NULL DEFAULT 'DRAFT'
        CHECK (application_status IN (
            'DRAFT', 'READY_FOR_SUBMISSION', 'SUBMITTED', 'UNDER_VERIFICATION',
            'ADDITIONAL_INFO_REQUIRED', 'APPROVED', 'REJECTED', 'FAILED', 'CANCELLED'
        )),
    submitted_at              TIMESTAMP WITH TIME ZONE,
    last_updated_at           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    decision_at               TIMESTAMP WITH TIME ZONE,
    created_at                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    version                   INT NOT NULL DEFAULT 1
);

CREATE INDEX IF NOT EXISTS idx_application_records_service ON application_records (service_code);
CREATE INDEX IF NOT EXISTS idx_application_records_status ON application_records (application_status);
CREATE INDEX IF NOT EXISTS idx_application_records_ext_ref ON application_records (external_portal_reference)
    WHERE external_portal_reference IS NOT NULL;

-- 7. ApplicationStatusHistory (append-only immutable transition audit trail)
CREATE TABLE IF NOT EXISTS application_status_history (
    id                 VARCHAR(64) PRIMARY KEY,
    application_id     VARCHAR(64) NOT NULL REFERENCES application_records(id) ON DELETE CASCADE,
    previous_status    VARCHAR(32),
    new_status         VARCHAR(32) NOT NULL,
    changed_by_user_id VARCHAR(128),
    change_source      VARCHAR(32) NOT NULL DEFAULT 'SYSTEM'
        CHECK (change_source IN ('SYSTEM', 'CITIZEN', 'OPERATOR', 'ADMIN')),
    remarks            TEXT,
    internal_remarks   TEXT,
    changed_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    metadata           TEXT
);

CREATE INDEX IF NOT EXISTS idx_app_status_history_app ON application_status_history (application_id, changed_at DESC);

-- 8. DocumentMetadata (metadata only — binary files stay in external/object storage)
CREATE TABLE IF NOT EXISTS document_metadata (
    id                  VARCHAR(64) PRIMARY KEY,
    document_reference  VARCHAR(64) UNIQUE NOT NULL,
    citizen_id          VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    document_type       VARCHAR(64) NOT NULL,
    original_filename   VARCHAR(255) NOT NULL,
    content_type        VARCHAR(128) NOT NULL,
    file_size           BIGINT NOT NULL CHECK (file_size >= 0),
    storage_provider    VARCHAR(32) NOT NULL DEFAULT 'LOCAL_ENCRYPTED',
    storage_key         VARCHAR(512) NOT NULL,
    checksum            VARCHAR(128),
    upload_status       VARCHAR(32) NOT NULL DEFAULT 'UPLOADED'
        CHECK (upload_status IN ('PENDING', 'UPLOADED', 'FAILED', 'DELETED')),
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_status IN ('UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED')),
    uploaded_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_document_metadata_citizen ON document_metadata (citizen_id);

-- 9. ApplicationDocument (many-to-many join with explicit reuse tracking)
CREATE TABLE IF NOT EXISTS application_documents (
    id                  VARCHAR(64) PRIMARY KEY,
    application_id      VARCHAR(64) NOT NULL REFERENCES application_records(id) ON DELETE CASCADE,
    document_id         VARCHAR(64) NOT NULL REFERENCES document_metadata(id) ON DELETE CASCADE,
    document_purpose    VARCHAR(64) NOT NULL,
    attached_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    attached_by_user_id VARCHAR(128) NOT NULL,
    UNIQUE (application_id, document_id, document_purpose)
);

CREATE INDEX IF NOT EXISTS idx_app_docs_application ON application_documents (application_id);
CREATE INDEX IF NOT EXISTS idx_app_docs_document ON application_documents (document_id);

-- 10. ConsentRecord (explicit per-request / per-operation citizen consent + revocation)
CREATE TABLE IF NOT EXISTS consent_records (
    id                   VARCHAR(64) PRIMARY KEY,
    citizen_id           VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    service_request_id   VARCHAR(64) NOT NULL REFERENCES service_requests(id) ON DELETE CASCADE,
    service_operation_id VARCHAR(64) REFERENCES service_operations(id) ON DELETE CASCADE,
    consent_type         VARCHAR(64) NOT NULL,
    consent_status       VARCHAR(32) NOT NULL DEFAULT 'GRANTED'
        CHECK (consent_status IN ('GRANTED', 'REVOKED')),
    consent_version      VARCHAR(16) NOT NULL DEFAULT 'v1.0',
    consented_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    revoked_at           TIMESTAMP WITH TIME ZONE,
    metadata             TEXT
);

CREATE INDEX IF NOT EXISTS idx_consent_records_request ON consent_records (service_request_id);
CREATE INDEX IF NOT EXISTS idx_consent_records_operation ON consent_records (service_operation_id);
CREATE INDEX IF NOT EXISTS idx_consent_records_citizen ON consent_records (citizen_id);

-- 11. ApplicationExecutionEvent (safe domain event trace — no secrets or raw IDs)
CREATE TABLE IF NOT EXISTS application_execution_events (
    id                   VARCHAR(64) PRIMARY KEY,
    service_request_id   VARCHAR(64) NOT NULL REFERENCES service_requests(id) ON DELETE CASCADE,
    service_operation_id VARCHAR(64) REFERENCES service_operations(id) ON DELETE CASCADE,
    application_id       VARCHAR(64) REFERENCES application_records(id) ON DELETE CASCADE,
    event_type           VARCHAR(64) NOT NULL,
    actor_type           VARCHAR(32) NOT NULL,
    actor_id             VARCHAR(128),
    event_data           TEXT,
    occurred_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_exec_events_request ON application_execution_events (service_request_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_exec_events_app ON application_execution_events (application_id, occurred_at DESC);
