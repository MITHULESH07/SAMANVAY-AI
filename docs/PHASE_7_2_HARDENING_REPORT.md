# SAMANVAY AI — Phase 7.2 Security Hardening Report

**Module:** Phase 7.2 — Secure Document Vault Hardening & Security Remediation  
**Baseline Commit:** `72ee84870122e71ac17b92f5ba98a999072b235d`  
**Date:** 2026-12-29  
**Environment:** Isolated local PostgreSQL (`127.0.0.1:5433/samanvay_qa`), `orchestrator-service`, Apache PDFBox `3.0.4`, temporary isolated storage. No production Supabase, `backend-spring/.env`, or applied migrations (`V1`–`V6`) were modified.

---

## 1. Issues Remediated & Resolutions

| # | Issue | Resolution | Verification |
|---|---|---|---|
| 1 | Client could supply arbitrary `requirementCode` or spoof `documentType` | `DocumentVaultService.validateRequirementCode()` loads trusted `serviceCode` + `operationType` from DB and validates against `TrustedServiceCatalog.getDocumentRequirements()`. Rejects unknown/cross-service codes with `400` and ignores client `documentType`. Re-validated inside the locked transaction. | `testTrustedRequirementEnforcementAndClientDocumentTypeIgnored` |
| 2 | `scanner-mode` defaulted to `LOCAL_DEV_EICAR` | Default changed to **`FAIL_CLOSED`** in `application.yml` and `@Value`. Added startup guard throwing `IllegalStateException` if `prod`/`production` profile is active with `LOCAL_DEV_EICAR`. Added mock `ServerSocket` ClamAV TCP `INSTREAM` protocol tests (`OK`, `FOUND`, malformed, timeout, unavailable). | `testProdProfileRefusesDevScannerAndClamAvProtocolHandling` |
| 3 | Regex-only PDF checks & post-decode image checks | Added maintained **Apache PDFBox 3.0.4** (`Loader.loadPDF`) rejecting encrypted PDFs, zero-page/malformed PDFs, page limit overflow, `getJavaScript()`, `getEmbeddedFiles()`, `/OpenAction`, `/AA`, XFA, and prohibited COS keys (`/JS`, `/Launch`, `/RichMedia`, `/SubmitForm`). Added **pre-decode `ImageReader` dimension & pixel-count checks** (`maxImagePixels=16,000,000`) preventing decompression bombs, followed by safe PNG/JPEG re-encoding to strip trailing polyglot bytes & EXIF. | `testValidatorAndStoragePathTraversalAndScannerFailClosed`, `testStreamSizeLimitAndImagePixelBombProtection` |
| 4 | Controller used unbounded `MultipartFile.getBytes()` | Replaced with `uploadDocumentStream()` / `replaceDocumentStream()` calling `FileContentValidator.validateStream(InputStream, filename)`, streaming into a bounded temporary file (aborting immediately above `maxFileSizeBytes`) with `finally` temp-file deletion. | `testStreamSizeLimitAndImagePixelBombProtection` |
| 5 | Concurrent replacements could race on the same old association | Inside the transaction (after locking `application_records ... FOR UPDATE OF a`), locks old `application_documents` row (`FOR UPDATE OF ad`), verifies `ACTIVE` + owner, updates with `WHERE id = ? AND application_id = ? AND association_status = 'ACTIVE'`, and asserts `updatedRows == 1` — throwing `409 REPLACEMENT_CONFLICT` otherwise. | `testConcurrentReplacementsAllowExactlyOneActiveReplacement` |
| 6 | Application closure race between pre-check and DB persist | After acquiring `FOR UPDATE OF a` inside the transaction, re-checks `application_status` (`APPROVED`, `REJECTED`, `CANCELLED`, `FAILED` → `409 APPLICATION_CLOSED` + compensating storage delete). | Code-enforced inside `doUpload()` |
| 7 | Orphan storage objects left if compensating delete fails | Added [VaultOrphanReconciler.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/VaultOrphanReconciler.java) scanning strictly generated `vault/<citizenId>/<uuid>` keys, honoring configurable grace period, checking DB metadata before deletion, auditing deletions, and reporting metadata rows pointing to missing files without auto-deleting metadata. | `testOrphanReconcilerGracePeriodAndMissingMetadataDetection` |

---

## 2. Files Changed

- [pom.xml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/pom.xml) — Added `org.apache.pdfbox:pdfbox:3.0.4`.
- [application.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/application.yml) — Default `scanner-mode: FAIL_CLOSED`, added `max-image-pixels` and `orphan-grace-minutes`.
- [FileContentValidator.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/FileContentValidator.java) — PDFBox 3.0.4 validation, pre-decode `ImageReader` pixel-bomb guard, safe image re-encoding, bounded `validateStream()`.
- [VaultOrphanReconciler.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/VaultOrphanReconciler.java) — New idempotent orphan reconciliation utility.
- [DocumentVaultService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/DocumentVaultService.java) — Trusted requirement catalog enforcement, prod scanner guard, streaming APIs, transactional replacement locking & row-count check, lifecycle re-check.
- [DocumentVaultController.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/vault/DocumentVaultController.java) — Switched multipart upload/replace to `file.getInputStream()` streaming methods.
- [Phase72DocumentVaultPostgresIntegrationTests.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/vault/Phase72DocumentVaultPostgresIntegrationTests.java) — Expanded from 4 to **9** comprehensive tests.

---

## 3. Exact Local Test Results (`REQUIRE_POSTGRES_IT=true`)

Command:
```powershell
mvn -o -pl orchestrator-service -am test `
  "-Dtest=OperatorCycle5PostgresIntegrationTests,Phase71NotificationsPostgresIntegrationTests,Phase72DocumentVaultPostgresIntegrationTests,Phase73WorkflowBridgePostgresIntegrationTests" `
  "-Dsurefire.failIfNoSpecifiedTests=false"
```

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `OperatorCycle5PostgresIntegrationTests` | 10 | 0 | 0 | 0 |
| `Phase71NotificationsPostgresIntegrationTests` | 3 | 0 | 0 | 0 |
| `Phase72DocumentVaultPostgresIntegrationTests` | 9 | 0 | 0 | 0 |
| `Phase73WorkflowBridgePostgresIntegrationTests` | 4 | 0 | 0 | 0 |
| **Total** | **26** | **0** | **0** | **0** |

**Result:** `BUILD SUCCESS` (`01:26 min`, `EXIT 0`).

---

## 4. Remaining Limitations & Production Requirements

- **Not Implemented / Explicitly Documented Limitations:**
  - Full commercial Content Disarm and Reconstruction (CDR) for PDFs is **not** implemented (PDFBox 3.0.4 performs structural validation and active-content rejection, not full PDF reconstruction).
  - After bounded streaming to a temporary file, `FileContentValidator` and `MalwareScannerProvider.scan(byte[])` still materialize validated bytes up to the `5 MB` cap (`maxFileSizeBytes`). Full end-to-end zero-array streaming to S3/ClamAV is deferred.
  - `VaultOrphanReconciler` is implemented and tested as a callable component; a production scheduled cron/daemon trigger is not yet wired.
- **Deployment-Dependent (Not Locally Verified Against Real Infrastructure):**
  - `S3_COMPATIBLE_SSE_KMS` storage requires AWS SDK v2 client wiring, private bucket with Block Public Access, SSE-KMS key, and least-privilege IAM credentials.
  - Real `CLAMAV` daemon (`VAULT_SCANNER_MODE=CLAMAV`, `VAULT_CLAMAV_HOST`, `VAULT_CLAMAV_PORT`).
- **GitHub Actions CI:** Pending commit & push of this hardening pass.
