-- SAMANVAY AI Module 1: Authentication, RBAC, Refresh Token Rotation, and Security Audit Logs
-- Safe to run idempotently against an existing PostgreSQL database.

CREATE TABLE IF NOT EXISTS user_profiles (
    citizen_id   VARCHAR(128) PRIMARY KEY,
    name         VARCHAR(255),
    dob          VARCHAR(64),
    gender       VARCHAR(64),
    state        VARCHAR(128),
    city         VARCHAR(128),
    pincode      VARCHAR(32),
    mobile       VARCHAR(64),
    email        VARCHAR(255),
    address      TEXT,
    verified     BOOLEAN DEFAULT TRUE,
    profile_json TEXT,
    updated_at   VARCHAR(64)
);

CREATE TABLE IF NOT EXISTS workflow_states (
    request_id     VARCHAR(128) PRIMARY KEY,
    citizen_id     VARCHAR(128),
    status         VARCHAR(64),
    intent         VARCHAR(128),
    query_text     TEXT,
    approval_state VARCHAR(64),
    duration_ms    BIGINT DEFAULT 0,
    state_json     TEXT,
    created_at     VARCHAR(64),
    updated_at     VARCHAR(64)
);

CREATE TABLE IF NOT EXISTS user_accounts (
    citizen_id            VARCHAR(128) PRIMARY KEY,
    email                 VARCHAR(255) UNIQUE NOT NULL,
    name                  VARCHAR(255),
    password_hash         VARCHAR(255) NOT NULL,
    salt                  VARCHAR(128) NOT NULL DEFAULT '',
    created_at            VARCHAR(64),
    updated_at            VARCHAR(64)
);

-- Extend user_accounts with Module 1 enterprise auth columns
ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS phone VARCHAR(32);
ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS account_status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS failed_login_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS locked_until TIMESTAMP WITH TIME ZONE;
ALTER TABLE user_accounts ADD COLUMN IF NOT EXISTS password_algo VARCHAR(32) NOT NULL DEFAULT 'BCRYPT';

CREATE UNIQUE INDEX IF NOT EXISTS idx_user_accounts_email_lower ON user_accounts (LOWER(email));
CREATE UNIQUE INDEX IF NOT EXISTS idx_user_accounts_phone_unique ON user_accounts (phone) WHERE phone IS NOT NULL AND phone <> '';

-- Roles table
CREATE TABLE IF NOT EXISTS roles (
    id   SERIAL PRIMARY KEY,
    name VARCHAR(32) UNIQUE NOT NULL
);

INSERT INTO roles (name) VALUES ('CITIZEN'), ('OPERATOR'), ('ADMIN')
ON CONFLICT (name) DO NOTHING;

-- User <-> Role join table
CREATE TABLE IF NOT EXISTS user_roles (
    user_id VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    role_id INT NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

-- Refresh tokens (ONLY SHA-256 hash is ever stored — never raw tokens)
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id                   VARCHAR(64) PRIMARY KEY,
    user_id              VARCHAR(128) NOT NULL REFERENCES user_accounts(citizen_id) ON DELETE CASCADE,
    token_hash           VARCHAR(128) UNIQUE NOT NULL,
    expires_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at           TIMESTAMP WITH TIME ZONE,
    replaced_by_token_id VARCHAR(64),
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_hash ON refresh_tokens (token_hash);

-- Security audit logs (no passwords, tokens, Aadhaar/PAN/Voter IDs in safe_metadata)
CREATE TABLE IF NOT EXISTS audit_logs (
    id            VARCHAR(64) PRIMARY KEY,
    actor_id      VARCHAR(128),
    action        VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64),
    resource_id   VARCHAR(128),
    timestamp     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    outcome       VARCHAR(32) NOT NULL,
    safe_metadata TEXT
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_actor ON audit_logs (actor_id);
CREATE INDEX IF NOT EXISTS idx_audit_logs_timestamp ON audit_logs (timestamp DESC);
CREATE INDEX IF NOT EXISTS idx_workflow_citizen ON workflow_states (citizen_id);
