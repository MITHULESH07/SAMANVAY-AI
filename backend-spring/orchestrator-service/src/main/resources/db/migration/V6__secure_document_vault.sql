-- Phase 7.2: Secure Document Vault extensions (idempotent, preserves V1-V5).
-- Extends existing document_metadata and application_documents tables and adds
-- immutable document_verification_history for audited operator verification.

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS scan_status VARCHAR(32) NOT NULL DEFAULT 'PENDING';

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS scanned_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS scan_detail VARCHAR(255);

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS retention_until TIMESTAMP WITH TIME ZONE;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS replaced_by_document_id VARCHAR(64) REFERENCES document_metadata(id) ON DELETE SET NULL;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS verified_by_operator_id VARCHAR(128);

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS verified_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS rejection_reason TEXT;

ALTER TABLE document_metadata
    ADD COLUMN IF NOT EXISTS internal_remarks TEXT;

ALTER TABLE document_metadata
    DROP CONSTRAINT IF EXISTS chk_document_metadata_scan_status;

ALTER TABLE document_metadata
    ADD CONSTRAINT chk_document_metadata_scan_status
    CHECK (scan_status IN ('PENDING', 'CLEAN', 'INFECTED', 'SCAN_FAILED'));

CREATE INDEX IF NOT EXISTS idx_document_metadata_scan_status
    ON document_metadata (scan_status);

CREATE INDEX IF NOT EXISTS idx_document_metadata_deleted_at
    ON document_metadata (deleted_at)
    WHERE deleted_at IS NULL;

ALTER TABLE application_documents
    ADD COLUMN IF NOT EXISTS requirement_code VARCHAR(64) NOT NULL DEFAULT 'SUPPORTING_DOCUMENT';

ALTER TABLE application_documents
    ADD COLUMN IF NOT EXISTS association_status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE application_documents
    ADD COLUMN IF NOT EXISTS replaced_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE application_documents
    DROP CONSTRAINT IF EXISTS chk_app_docs_association_status;

ALTER TABLE application_documents
    ADD CONSTRAINT chk_app_docs_association_status
    CHECK (association_status IN ('ACTIVE', 'REPLACED', 'DETACHED'));

CREATE INDEX IF NOT EXISTS idx_app_docs_active_req
    ON application_documents (application_id, requirement_code, association_status);

CREATE TABLE IF NOT EXISTS document_verification_history (
    id                 VARCHAR(64) PRIMARY KEY,
    document_id        VARCHAR(64) NOT NULL REFERENCES document_metadata(id) ON DELETE CASCADE,
    application_id     VARCHAR(64) REFERENCES application_records(id) ON DELETE SET NULL,
    action             VARCHAR(48) NOT NULL,
    previous_status    VARCHAR(32),
    new_status         VARCHAR(32),
    actor_id           VARCHAR(128) NOT NULL,
    actor_role         VARCHAR(32) NOT NULL,
    citizen_reason     TEXT,
    internal_remarks   TEXT,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_doc_ver_hist_doc
    ON document_verification_history (document_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_doc_ver_hist_app
    ON document_verification_history (application_id, created_at DESC);
