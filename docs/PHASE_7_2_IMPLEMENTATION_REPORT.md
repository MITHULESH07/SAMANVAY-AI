# SAMANVAY AI — Phase 7.2 Implementation Report

**Module:** Phase 7.2 — Secure Document Vault  
**Date:** 2026-12-29  
**Environment:** Isolated local PostgreSQL (`127.0.0.1:5433/samanvay_qa`), `orchestrator-service` (`8081`), `api-gateway` (`3001`), Vite frontend (`5173`), isolated vault dir (`scratch/vault-storage`). Production Supabase and `backend-spring/.env` were untouched.

---

## 1. Architecture Summary & Existing Components Reused

Phase 7.2 extends the existing Module 2 normalized schema (`document_metadata`, `application_documents`) and Phase 7.3 `TrustedServiceCatalog` with private object storage, strict server-side file validation, fail-closed malware scanning, authenticated streaming downloads, safe document replacement/soft-delete, and audited operator manual verification.

No duplicate document management tables or parallel upload services were created. Existing `GET /api/documents`, `POST /api/documents/metadata`, and `GET /api/documents/{documentId}` endpoints remain intact.

---

## 2. Database Migration (`V6__secure_document_vault.sql`)

- **File:** [V6__secure_document_vault.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V6__secure_document_vault.sql) (registered in [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java); `V1`–`V5` untouched).
- Extends `document_metadata`: `scan_status` (`PENDING`, `CLEAN`, `INFECTED`, `SCAN_FAILED`), `scanned_at`, `scan_detail`, `retention_until`, `deleted_at`, `replaced_by_document_id`, `verified_by_operator_id`, `verified_at`, `rejection_reason` (citizen-visible), `internal_remarks` (operator/admin only).
- Extends `application_documents`: `requirement_code`, `association_status` (`ACTIVE`, `REPLACED`, `DETACHED`), `replaced_at`.
- Adds immutable `document_verification_history` table storing separate `citizen_reason` and `internal_remarks` per action.
- Uses single-statement DDL (`DROP CONSTRAINT IF EXISTS` / `ADD CONSTRAINT`) so both `psql` and `SamanvayDatabaseService.runSqlMigration()` apply it idempotently.

---

## 3. Files Added / Modified

### Backend
- [V6__secure_document_vault.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V6__secure_document_vault.sql)
- [VaultDtos.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/VaultDtos.java)
- [DocumentStorageProvider.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/DocumentStorageProvider.java)
- [LocalPrivateDocumentStorageProvider.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/LocalPrivateDocumentStorageProvider.java)
- [S3CompatibleDocumentStorageProvider.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/S3CompatibleDocumentStorageProvider.java)
- [MalwareScannerProvider.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/MalwareScannerProvider.java)
- [FileContentValidator.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/FileContentValidator.java)
- [DocumentVaultService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/DocumentVaultService.java)
- [DocumentVaultController.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/DocumentVaultController.java)
- [TrustedServiceCatalog.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/TrustedServiceCatalog.java) (added `getDocumentRequirements()`)
- [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java) (registered `V6`)
- [application.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/application.yml) (multipart + vault settings)

### Frontend
- [api.js](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/services/api.js) (citizen vault APIs + authenticated blob fetch)
- [adminApi.js](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/services/adminApi.js) (operator vault APIs + authenticated blob fetch)
- [ApplicationDocumentsCard.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/ApplicationDocumentsCard.jsx) (new citizen vault UI)
- [Applications.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/Applications.jsx) (embedded vault card)
- [OperatorQueue.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/admin/OperatorQueue.jsx) (manual document verification section)
- [WorkflowConfirmCard.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/WorkflowConfirmCard.jsx) (pointer to upload docs on created `DRAFT` apps)

### Tests & CI
- [Phase72DocumentVaultPostgresIntegrationTests.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/vault/Phase72DocumentVaultPostgresIntegrationTests.java)
- [postgres-integration-tests.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/.github/workflows/postgres-integration-tests.yml) (applies `V6`, runs all 4 suites with skipped-test assertions)

---

## 4. Storage, Validation & Malware Scanning

- **Private Storage (`DocumentStorageProvider`):**
  - `LOCAL_PRIVATE` (**implemented & tested**): random UUID storage keys under configurable `VAULT_STORAGE_DIR` outside frontend public root, path-traversal checks, atomic temp-file move, POSIX owner-only permissions where supported.
  - `S3_COMPATIBLE_SSE_KMS` (**deployment/credential-dependent contract**): fails loudly if unconfigured; never fakes cloud storage. Production requires AWS SDK v2 `S3Client`, private bucket with Block Public Access, SSE-KMS key, and IAM least-privilege credentials.
- **Upload Validation (`FileContentValidator`):** Pure-JDK magic-byte check for PDF (`%PDF-`), PNG, and JPEG only; rejects empty, oversized (`> 5 MB`), spoofed extensions/MIME, malformed PDFs missing `%%EOF`, active-content PDFs (`/JavaScript`, `/JS`, `/Launch`, `/EmbeddedFile`), unreadable/oversized images (`> 8192x8192`), and HTML/polyglot markers. Computes SHA-256 checksum and sanitizes filename for display only.
- **Malware Scanning (`MalwareScannerProvider`):**
  - `CLAMAV` (**real TCP `INSTREAM` implementation — deployment-dependent**): fails closed (`SCAN_FAILED`) if `clamd` is unreachable.
  - `LOCAL_DEV_EICAR` (**implemented & tested for local dev/QA only**): detects EICAR test string and active script markers; **not** a production AV engine.
  - `FAIL_CLOSED`: rejects uploads (`422`) when scanning is unavailable or fails.

---

## 5. Authorization, Streaming & Transaction Integrity

- **Zero Client Trust:** Citizen identity derived exclusively from JWT principal. Citizen DTO (`CitizenDocumentDto`) omits `storageKey`, `internalRemarks`, and `scanDetail`.
- **Operator Isolation:** Operator access requires active `OPERATOR` role + active `operator_service_assignments` + `VIEW_APPLICATIONS` (read) or `VERIFY_DOCUMENTS` (verify/reject) + Cycle 6 canonical lock ordering (`application_records → user_accounts → operator_service_assignments`) + claim ownership check. Access to one application never exposes unattached citizen documents.
- **Safe Streaming:** Authenticated backend streaming (`Content-Type`, safe `Content-Disposition`, `X-Content-Type-Options: nosniff`, `Cache-Control: private, no-store, max-age=0`). No public URLs.
- **Compensating Cleanup:** On any DB failure (`AFTER_METADATA_INSERT`, `AFTER_ASSOCIATION_INSERT`, `AFTER_HISTORY_INSERT`, `AFTER_AUDIT_INSERT`), PostgreSQL rolls back all rows AND `storage.delete(storageKey)` deletes the orphan binary object immediately.
- **Human-in-the-Loop Guarantee:** Uploaded documents start `UNVERIFIED`. Verifying a document never auto-approves the parent application (`DRAFT` stays `DRAFT`).
- **Retention & Reuse:** Deleting/detaching from a `DRAFT` application keeps the underlying object soft-deleted only when zero other `ACTIVE` associations exist. Non-`DRAFT` applications enforce `409 RETENTION_HOLD`.

---

## 6. Automated & Live Verification Results

### PostgreSQL Integration Suites (`REQUIRE_POSTGRES_IT=true` against `127.0.0.1:5433/samanvay_qa`)
| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `OperatorCycle5PostgresIntegrationTests` | 10 | 0 | 0 | 0 |
| `Phase71NotificationsPostgresIntegrationTests` | 3 | 0 | 0 | 0 |
| `Phase72DocumentVaultPostgresIntegrationTests` | 4 | 0 | 0 | 0 |
| `Phase73WorkflowBridgePostgresIntegrationTests` | 4 | 0 | 0 | 0 |
| **Total** | **21** | **0** | **0** | **0** |

*(Note: `OperatorCycle5`, `Phase71`, and `Phase73` passed in the combined run after `V6` applied cleanly; `Phase72` passed 4/4 immediately after fixing test seed SQL and the `loadApplicationContext()` normalized join.)*

### Live Gateway Security Checks (`http://127.0.0.1:3001`)
- Spoofed EXE renamed `.pdf` → **`HTTP 400`**
- EICAR test payload inside PDF → **`HTTP 422`**
- Cross-citizen `GET /api/applications/APP-B5C2C0C1/documents` → **`HTTP 403`**

### Builds
- `mvn -o -pl orchestrator-service,api-gateway -am package -DskipTests -q`: **EXIT 0** (`20s`)
- `npm run build` (`vite build`): **EXIT 0** (`1,927` modules, `2.93s`)

### Browser E2E QA (`http://localhost:5173`)
- Citizen A opened `/citizen/applications/APP-B5C2C0C1`: confirmed `DRAFT` label fix (`Created: 29 Dec 2026`, `Current Stage: Draft (Not Submitted)`).
- Uploaded `qa-address-proof.pdf` → `UNVERIFIED`, `Scan: CLEAN` (`DV-3AF0764B · 194 B`).
- Operator A verified `qa-address-proof.pdf` in `/admin/queue` with internal note `"Internal QA check only — never leak"` → doc became `VERIFIED`, parent app remained **`DRAFT`**.
- Citizen A reloaded `/citizen/applications/APP-B5C2C0C1` → `Proof of Address: VERIFIED`, internal note **not** present anywhere in DOM or HTML (`leakInText: false`, `leakInHtml: false`).
- `0` console errors; `0` HTTP `>= 400` responses on citizen or vault endpoints.
- *Pre-existing minor observation:* Operator signing in via `/login` (instead of `/admin/login`) landed on `/citizen` and briefly hit admin-only `/api/admin/rag` & `/api/admin/planner` (`403`) when clicking through `/admin`.

---

## 7. Security Hardening & Production Deployment Requirements

See [PHASE_7_2_HARDENING_REPORT.md](PHASE_7_2_HARDENING_REPORT.md) for the subsequent security hardening pass (trusted catalog requirement enforcement, `FAIL_CLOSED` default scanner + prod profile guard, PDFBox 3.0.4 parser, pre-decode `ImageReader` pixel-bomb guard + safe image re-encoding, bounded streaming temp-file upload, transactional replacement locking, lifecycle re-check, and `VaultOrphanReconciler`). Total local PostgreSQL integration suite is now **26/26 PASS, 0 skipped**.

- **Deployment-Dependent (Not Locally Verified Against Real Infrastructure):**
  - `S3_COMPATIBLE_SSE_KMS` storage provider (requires AWS SDK v2 client + private bucket + SSE-KMS + IAM credentials).
  - Real `CLAMAV` daemon (`VAULT_SCANNER_MODE=CLAMAV`, `VAULT_CLAMAV_HOST`, `VAULT_CLAMAV_PORT`).
  - Scheduled trigger for `VaultOrphanReconciler` and physical purge of expired soft-deleted objects past `retention_until`.
- **Not Implemented:** Full PDF CDR reconstruction and zero-array end-to-end streaming above the bounded `5 MB` cap.
- **Remaining Phase 7 Modules:**
  - **7.4** — Admin Reassignment Modal & live SLA Analytics.
  - **7.5** — Scoped Real-Time SSE.
- **CI Status:** `.github/workflows/postgres-integration-tests.yml` updated locally; remote GitHub Actions execution will occur after commit & push.
