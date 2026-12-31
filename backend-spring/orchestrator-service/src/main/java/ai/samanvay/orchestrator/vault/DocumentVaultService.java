package ai.samanvay.orchestrator.vault;

import ai.samanvay.common.domain.VaultDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.SecretValidation;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.TrustedServiceCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.Semaphore;

/**
 * Phase 7.2 — Secure Document Vault core service.
 * Reuses existing document_metadata, application_documents, audit_logs, and
 * application_execution_events tables with canonical Cycle 6 locking.
 */
@Service
public class DocumentVaultService {

    private static final Logger log = LoggerFactory.getLogger(DocumentVaultService.class);

    public enum VaultFailureStage {
        NONE,
        AFTER_METADATA_INSERT,
        AFTER_ASSOCIATION_INSERT,
        AFTER_HISTORY_INSERT,
        AFTER_AUDIT_INSERT
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String msg) { super(msg); }
    }
    public static class ForbiddenException extends RuntimeException {
        public ForbiddenException(String msg) { super(msg); }
    }
    public static class BadRequestException extends RuntimeException {
        public BadRequestException(String msg) { super(msg); }
    }
    public static class ConflictException extends RuntimeException {
        public final String code;
        public ConflictException(String code, String msg) { super(msg); this.code = code; }
    }
    public static class UnprocessableException extends RuntimeException {
        public final String code;
        public UnprocessableException(String code, String msg) { super(msg); this.code = code; }
    }

    public record StreamableDocument(
            String id,
            String documentReference,
            String originalFilename,
            String contentType,
            long fileSize,
            String checksumSha256,
            String storageKey,
            InputStream stream
    ) {}

    private final SamanvayDatabaseService db;
    private final TrustedServiceCatalog catalog;
    private final ObjectMapper mapper;
    private final DocumentStorageProvider storage;
    private final MalwareScannerProvider scanner;
    private final FileContentValidator validator;
    private final long maxFileSizeBytes;
    private final int maxDocsPerApplication;
    private final int retentionDays;
    private final Semaphore uploadPermits;

    private volatile VaultFailureStage failureHook = VaultFailureStage.NONE;

    @Autowired
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            Environment env,
            @Value("${samanvay.vault.storage-provider:LOCAL_PRIVATE}") String storageProvider,
            @Value("${samanvay.vault.storage-dir:${user.home}/.samanvay/vault-storage}") String storageDir,
            @Value("${samanvay.vault.s3.bucket:}") String s3Bucket,
            @Value("${samanvay.vault.s3.region:}") String s3Region,
            @Value("${samanvay.vault.s3.endpoint:}") String s3Endpoint,
            @Value("${samanvay.vault.s3.kms-key-id:}") String s3KmsKeyId,
            @Value("${samanvay.vault.s3.path-style-access:false}") boolean s3PathStyleAccess,
            @Value("${samanvay.vault.s3.timeout-ms:15000}") long s3TimeoutMs,
            @Value("${samanvay.vault.max-file-size-bytes:5242880}") long maxFileSizeBytes,
            @Value("${samanvay.vault.max-documents-per-application:12}") int maxDocsPerApplication,
            @Value("${samanvay.vault.max-pdf-pages:50}") int maxPdfPages,
            @Value("${samanvay.vault.max-image-dimension:8192}") int maxImageDimension,
            @Value("${samanvay.vault.max-image-pixels:16000000}") long maxImagePixels,
            @Value("${samanvay.vault.max-concurrent-uploads:16}") int maxConcurrentUploads,
            @Value("${samanvay.vault.retention-days:365}") int retentionDays,
            @Value("${samanvay.vault.scanner-mode:FAIL_CLOSED}") String scannerMode,
            @Value("${samanvay.vault.clamav-host:127.0.0.1}") String clamavHost,
            @Value("${samanvay.vault.clamav-port:3310}") int clamavPort,
            @Value("${samanvay.vault.clamav-connect-timeout-ms:3000}") int clamavConnectTimeoutMs,
            @Value("${samanvay.vault.clamav-read-timeout-ms:${samanvay.vault.clamav-timeout-ms:5000}}") int clamavReadTimeoutMs) {
        this.db = db;
        this.catalog = catalog;
        this.mapper = mapper;
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxDocsPerApplication = maxDocsPerApplication;
        this.retentionDays = retentionDays;
        this.uploadPermits = new Semaphore(Math.max(1, maxConcurrentUploads), true);
        this.validator = new FileContentValidator(maxFileSizeBytes, maxPdfPages, maxImageDimension, maxImagePixels);

        // Phase 7.7 (F-76-03) + PR-2.1 (PRA-002): Explicitly validate VAULT_STORAGE_PROVIDER — never silently fall back!
        String normalizedProvider = storageProvider == null ? "" : storageProvider.trim().toUpperCase();
        String[] activeProfiles = env != null ? env.getActiveProfiles() : new String[0];
        boolean isProd = SecretValidation.isProductionProfile(activeProfiles);

        if ("LOCAL_PRIVATE".equals(normalizedProvider)) {
            if (isProd) {
                throw new IllegalStateException(
                        "SECURITY: LOCAL_PRIVATE document storage is prohibited in production profiles. Configure S3_COMPATIBLE storage.");
            }
            this.storage = new LocalPrivateDocumentStorageProvider(Path.of(storageDir));
        } else if ("S3".equals(normalizedProvider) || "S3_COMPATIBLE".equals(normalizedProvider)) {
            this.storage = new S3CompatibleDocumentStorageProvider(
                    s3Bucket, s3Region, s3KmsKeyId, s3Endpoint, s3PathStyleAccess, s3TimeoutMs, isProd);
        } else {
            throw new IllegalStateException(
                    "Unsupported VAULT_STORAGE_PROVIDER '" + storageProvider + "'. Allowed values: LOCAL_PRIVATE (dev/QA only), S3, S3_COMPATIBLE.");
        }

        // Production safety guard: refuse to boot with LOCAL_DEV_EICAR under prod/production profile!
        if (isProd && "LOCAL_DEV_EICAR".equalsIgnoreCase(scannerMode)) {
            throw new IllegalStateException(
                    "SECURITY: LOCAL_DEV_EICAR scanner mode is prohibited in production profiles. Configure VAULT_SCANNER_MODE=CLAMAV.");
        }

        if ("CLAMAV".equalsIgnoreCase(scannerMode)) {
            this.scanner = new MalwareScannerProvider.ClamAvScanner(clamavHost, clamavPort, clamavConnectTimeoutMs, clamavReadTimeoutMs);
        } else if ("LOCAL_DEV_EICAR".equalsIgnoreCase(scannerMode)) {
            log.warn("SECURITY: Document Vault using LOCAL_DEV_EICAR scanner (local dev/QA only — NOT production AV).");
            this.scanner = new MalwareScannerProvider.LocalDevEicarScanner();
        } else {
            this.scanner = new MalwareScannerProvider.FailClosedScanner("Scanner not configured (mode=" + scannerMode + ").");
        }
    }

    /** Backwards-compatible constructor preserving existing 23-arg callers (single clamavTimeoutMs). */
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            Environment env,
            String storageProvider,
            String storageDir,
            String s3Bucket,
            String s3Region,
            String s3Endpoint,
            String s3KmsKeyId,
            boolean s3PathStyleAccess,
            long s3TimeoutMs,
            long maxFileSizeBytes,
            int maxDocsPerApplication,
            int maxPdfPages,
            int maxImageDimension,
            long maxImagePixels,
            int maxConcurrentUploads,
            int retentionDays,
            String scannerMode,
            String clamavHost,
            int clamavPort,
            int clamavTimeoutMs) {
        this(db, catalog, mapper, env, storageProvider, storageDir, s3Bucket, s3Region, s3Endpoint, s3KmsKeyId,
                s3PathStyleAccess, s3TimeoutMs, maxFileSizeBytes, maxDocsPerApplication, maxPdfPages, maxImageDimension,
                maxImagePixels, maxConcurrentUploads, retentionDays, scannerMode, clamavHost, clamavPort,
                clamavTimeoutMs, clamavTimeoutMs);
    }

    /** Backwards-compatible constructor preserving existing 20-arg callers (without explicit S3 endpoint/path-style/timeout). */
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            Environment env,
            String storageProvider,
            String storageDir,
            String s3Bucket,
            String s3Region,
            String s3KmsKeyId,
            long maxFileSizeBytes,
            int maxDocsPerApplication,
            int maxPdfPages,
            int maxImageDimension,
            long maxImagePixels,
            int maxConcurrentUploads,
            int retentionDays,
            String scannerMode,
            String clamavHost,
            int clamavPort,
            int clamavTimeoutMs) {
        this(db, catalog, mapper, env, storageProvider, storageDir, s3Bucket, s3Region, "", s3KmsKeyId, false, 15_000L,
                maxFileSizeBytes, maxDocsPerApplication, maxPdfPages, maxImageDimension, maxImagePixels,
                maxConcurrentUploads, retentionDays, scannerMode, clamavHost, clamavPort, clamavTimeoutMs);
    }

    /** Backwards-compatible constructor preserving existing 19-arg callers (default maxConcurrentUploads=16). */
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            Environment env,
            String storageProvider,
            String storageDir,
            String s3Bucket,
            String s3Region,
            String s3KmsKeyId,
            long maxFileSizeBytes,
            int maxDocsPerApplication,
            int maxPdfPages,
            int maxImageDimension,
            long maxImagePixels,
            int retentionDays,
            String scannerMode,
            String clamavHost,
            int clamavPort,
            int clamavTimeoutMs) {
        this(db, catalog, mapper, env, storageProvider, storageDir, s3Bucket, s3Region, s3KmsKeyId,
                maxFileSizeBytes, maxDocsPerApplication, maxPdfPages, maxImageDimension, maxImagePixels,
                16, retentionDays, scannerMode, clamavHost, clamavPort, clamavTimeoutMs);
    }

    /** Test-friendly constructor allowing isolated storage & scanner injection. */
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            DocumentStorageProvider storage,
            MalwareScannerProvider scanner,
            long maxFileSizeBytes,
            int maxDocsPerApplication,
            int retentionDays) {
        this.db = db;
        this.catalog = catalog;
        this.mapper = mapper;
        this.storage = storage;
        this.scanner = scanner;
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxDocsPerApplication = maxDocsPerApplication;
        this.retentionDays = retentionDays;
        this.uploadPermits = new Semaphore(16, true);
        this.validator = new FileContentValidator(maxFileSizeBytes, 50, 8192);
    }

    public boolean isScannerReady() {
        return scanner.isReady();
    }

    public DocumentStorageProvider getStorage() {
        return storage;
    }

    public SamanvayDatabaseService getDb() {
        return db;
    }

    /** Test-friendly constructor with explicit concurrency limit. */
    public DocumentVaultService(
            SamanvayDatabaseService db,
            TrustedServiceCatalog catalog,
            ObjectMapper mapper,
            DocumentStorageProvider storage,
            MalwareScannerProvider scanner,
            long maxFileSizeBytes,
            int maxDocsPerApplication,
            int retentionDays,
            int maxConcurrentUploads) {
        this.db = db;
        this.catalog = catalog;
        this.mapper = mapper;
        this.storage = storage;
        this.scanner = scanner;
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxDocsPerApplication = maxDocsPerApplication;
        this.retentionDays = retentionDays;
        this.uploadPermits = new Semaphore(Math.max(1, maxConcurrentUploads), true);
        this.validator = new FileContentValidator(maxFileSizeBytes, 50, 8192);
    }

    public void setFailureHook(VaultFailureStage stage) {
        this.failureHook = stage != null ? stage : VaultFailureStage.NONE;
    }

    @PreDestroy
    public void close() {
        if (this.storage instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
                log.debug("Ignored error closing document storage provider on shutdown.");
            }
        }
    }

    // ==================== REQUIREMENTS ====================

    public List<DocumentRequirementDto> getRequirementsForApplication(String applicationId, AuthPrincipal principal) {
        try (Connection conn = db.openConnection()) {
            ApplicationContext ctx = loadApplicationContext(conn, applicationId, false);
            if (ctx == null) throw new NotFoundException("Application not found.");
            if (principal.isOwner(ctx.citizenId)) {
                return catalog.getDocumentRequirements(ctx.serviceCode, ctx.operationType, maxFileSizeBytes);
            }
            if (principal.isOperator() || principal.isAdmin()) {
                verifyOperatorReadAccess(conn, principal, ctx);
                return catalog.getDocumentRequirements(ctx.serviceCode, ctx.operationType, maxFileSizeBytes);
            }
            throw new ForbiddenException("Not authorized to view document requirements for this application.");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to load document requirements", e);
        }
    }

    // ==================== CITIZEN LIST ====================

    public List<CitizenDocumentDto> listCitizenDocuments(String applicationId, AuthPrincipal principal) {
        try (Connection conn = db.openConnection()) {
            ApplicationContext ctx = loadApplicationContext(conn, applicationId, false);
            if (ctx == null) throw new NotFoundException("Application not found.");
            if (!principal.isOwner(ctx.citizenId)) {
                throw new ForbiddenException("Not authorized to view documents for this application.");
            }
            String sql = """
                SELECT d.id, d.document_reference, ad.application_id, ad.requirement_code, d.document_type,
                       d.original_filename, d.content_type, d.file_size, d.checksum,
                       d.upload_status, d.scan_status, d.verification_status, ad.association_status,
                       d.rejection_reason, d.replaced_by_document_id, d.uploaded_at, d.verified_at
                FROM application_documents ad
                JOIN document_metadata d ON d.id = ad.document_id
                WHERE ad.application_id = ?
                ORDER BY CASE WHEN ad.association_status = 'ACTIVE' THEN 0 ELSE 1 END, ad.attached_at DESC
                """;
            List<CitizenDocumentDto> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, ctx.applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapCitizenDoc(rs));
                    }
                }
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to list application documents", e);
        }
    }

    // ==================== UPLOAD & ASSOCIATE ====================

    public CitizenDocumentDto uploadDocument(String applicationId,
                                             AuthPrincipal principal,
                                             String requirementCode,
                                             String documentType,
                                             String originalFilename,
                                             byte[] content) {
        return doUpload(applicationId, principal, requirementCode, originalFilename, content, null, null);
    }

    public CitizenDocumentDto uploadDocumentStream(String applicationId,
                                                   AuthPrincipal principal,
                                                   String requirementCode,
                                                   String originalFilename,
                                                   InputStream stream) {
        return doUpload(applicationId, principal, requirementCode, originalFilename, null, stream, null);
    }

    public CitizenDocumentDto replaceDocument(String oldDocumentId,
                                              String applicationId,
                                              AuthPrincipal principal,
                                              String originalFilename,
                                              byte[] content) {
        return doReplace(oldDocumentId, applicationId, principal, originalFilename, content, null);
    }

    public CitizenDocumentDto replaceDocumentStream(String oldDocumentId,
                                                    String applicationId,
                                                    AuthPrincipal principal,
                                                    String originalFilename,
                                                    InputStream stream) {
        return doReplace(oldDocumentId, applicationId, principal, originalFilename, null, stream);
    }

    private CitizenDocumentDto doReplace(String oldDocumentId,
                                         String applicationId,
                                         AuthPrincipal principal,
                                         String originalFilename,
                                         byte[] content,
                                         InputStream stream) {
        try (Connection conn = db.openConnection()) {
            String sql = """
                SELECT ad.application_id, ad.requirement_code, d.citizen_id, ad.association_status
                FROM application_documents ad
                JOIN document_metadata d ON d.id = ad.document_id
                WHERE d.id = ? AND (? IS NULL OR ? = '' OR ad.application_id = ?)
                ORDER BY CASE WHEN ad.association_status = 'ACTIVE' THEN 0 ELSE 1 END
                LIMIT 1
                """;
            String resolvedAppId;
            String reqCode;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, oldDocumentId);
                ps.setString(2, applicationId);
                ps.setString(3, applicationId);
                ps.setString(4, applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Document association not found.");
                    if (!principal.isOwner(rs.getString("citizen_id"))) {
                        throw new ForbiddenException("Not authorized to replace another citizen's document.");
                    }
                    if (!"ACTIVE".equals(rs.getString("association_status"))) {
                        throw new ConflictException("REPLACEMENT_CONFLICT",
                                "This document association is no longer ACTIVE and cannot be replaced.");
                    }
                    resolvedAppId = rs.getString("application_id");
                    reqCode = rs.getString("requirement_code");
                }
            }
            return doUpload(resolvedAppId, principal, reqCode, originalFilename, content, stream, oldDocumentId);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to prepare document replacement", e);
        }
    }

    private CitizenDocumentDto doUpload(String applicationId,
                                        AuthPrincipal principal,
                                        String requirementCode,
                                        String originalFilename,
                                        byte[] rawContent,
                                        InputStream rawStream,
                                        String replacingDocumentId) {
        // 0. Bounded concurrent upload admission (Phase 7.8 / F-76-06)
        if (!uploadPermits.tryAcquire()) {
            db.writeAuditLog(principal.userId(), "DOCUMENT_UPLOAD_THROTTLED", "DOCUMENT", applicationId, "RATE_LIMITED",
                    Map.of("reason", "concurrent_upload_limit"));
            throw new ConflictException("UPLOAD_CONCURRENCY_LIMIT",
                    "Too many concurrent document uploads in progress. Please retry shortly.");
        }

        FileContentValidator.ValidatedStream validatedStream = null;
        try {
        // 1. Pre-check ownership, application state, and TRUSTED requirement catalog!
        String reqCode = requirementCode == null ? "" : requirementCode.trim().toUpperCase();
        String trustedDocType;
        try (Connection conn = db.openConnection()) {
            ApplicationContext preCtx = loadApplicationContext(conn, applicationId, false);
            if (preCtx == null) throw new NotFoundException("Application not found.");
            if (!principal.isOwner(preCtx.citizenId)) {
                throw new ForbiddenException("Only the owning citizen may upload documents to this application.");
            }
            if (Set.of("APPROVED", "REJECTED", "CANCELLED", "FAILED").contains(preCtx.applicationStatus)) {
                throw new ConflictException("APPLICATION_CLOSED", "Cannot upload documents to a closed application.");
            }
            trustedDocType = validateRequirementCode(preCtx.serviceCode, preCtx.operationType, reqCode);
        } catch (SQLException e) {
            throw new IllegalStateException("Database error checking application", e);
        }

        // 2. Bounded validation (streaming temp-file path avoids full-file byte[] materialization!)
        String detectedMime;
        String sanitizedFilename;
        long fileSize;
        String checksumSha256;
        byte[] memoryBytes = null;
        try {
            if (rawStream != null) {
                validatedStream = validator.validateStreamToTempFile(rawStream, originalFilename);
                detectedMime = validatedStream.detectedContentType();
                sanitizedFilename = validatedStream.sanitizedFilename();
                fileSize = validatedStream.fileSize();
                checksumSha256 = validatedStream.checksumSha256();
            } else {
                FileContentValidator.ValidatedFile vf = validator.validate(rawContent, originalFilename);
                detectedMime = vf.detectedContentType();
                sanitizedFilename = vf.sanitizedFilename();
                fileSize = vf.fileSize();
                checksumSha256 = vf.checksumSha256();
                memoryBytes = vf.bytes();
            }
        } catch (FileContentValidator.InvalidFileException e) {
            db.writeAuditLog(principal.userId(), "DOCUMENT_UPLOAD_REJECTED", "DOCUMENT", applicationId, "INVALID_FILE",
                    Map.of("reason", e.getMessage()));
            throw new BadRequestException(e.getMessage());
        }

        // 3. Malware scan (fail closed, streaming for stream uploads!)
        MalwareScannerProvider.ScanResult scan;
        if (validatedStream != null) {
            try (InputStream scanIn = validatedStream.openStream()) {
                scan = scanner.scan(scanIn, fileSize);
            } catch (IOException e) {
                scan = new MalwareScannerProvider.ScanResult(MalwareScannerProvider.ScanStatus.SCAN_FAILED, "Stream scan read failure.");
            }
        } else {
            scan = scanner.scan(memoryBytes);
        }
        if (scan.status() == MalwareScannerProvider.ScanStatus.INFECTED) {
            db.writeAuditLog(principal.userId(), "DOCUMENT_MALWARE_DETECTED", "DOCUMENT", applicationId, "INFECTED",
                    Map.of("scanner", scanner.scannerName()));
            throw new UnprocessableException("MALWARE_DETECTED", "File rejected by security scanning.");
        }
        if (scan.status() == MalwareScannerProvider.ScanStatus.SCAN_FAILED) {
            db.writeAuditLog(principal.userId(), "DOCUMENT_SCAN_FAILED", "DOCUMENT", applicationId, "SCAN_FAILED",
                    Map.of("scanner", scanner.scannerName()));
            throw new UnprocessableException("SCAN_FAILED", "Security scanning is currently unavailable; file could not be accepted.");
        }

        // 4. Store privately (streaming directly from temp file for stream uploads!)
        String docId = "DOC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String docRef = "DV-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String storageKey = "vault/" + principal.userId() + "/" + UUID.randomUUID();
        boolean storedOnDisk = false;
        try {
            if (validatedStream != null) {
                try (InputStream storeIn = validatedStream.openStream()) {
                    storage.store(storageKey, storeIn, fileSize, detectedMime);
                }
            } else {
                storage.store(storageKey, new ByteArrayInputStream(memoryBytes), fileSize, detectedMime);
            }
            storedOnDisk = true;
        } catch (IOException e) {
            db.writeAuditLog(principal.userId(), "DOCUMENT_STORAGE_FAILED", "DOCUMENT", applicationId, "ERROR",
                    Map.of("provider", storage.providerName()));
            throw new IllegalStateException("Failed to store document securely.");
        }

        // 5. Persist metadata, association, history, event, audit inside ONE transaction
        Connection conn = null;
        try {
            conn = db.openConnection();
            conn.setAutoCommit(false);

            // Lock application_records first (Cycle 6 canonical order)
            ApplicationContext ctx = loadApplicationContext(conn, applicationId, true);
            if (ctx == null) throw new NotFoundException("Application not found.");
            if (!principal.isOwner(ctx.citizenId)) {
                throw new ForbiddenException("Only the owning citizen may upload documents to this application.");
            }
            // Re-check application lifecycle INSIDE the locked transaction (prevents closure race!)
            if (Set.of("APPROVED", "REJECTED", "CANCELLED", "FAILED").contains(ctx.applicationStatus)) {
                throw new ConflictException("APPLICATION_CLOSED", "Application transitioned to " + ctx.applicationStatus + " before upload completed.");
            }
            // Re-validate requirement inside transaction against locked service/operation
            String finalDocType = validateRequirementCode(ctx.serviceCode, ctx.operationType, reqCode);

            // Enforce per-application document limit
            int activeCount = countActiveAssociations(conn, ctx.applicationId);
            if (replacingDocumentId == null && activeCount >= maxDocsPerApplication) {
                throw new ConflictException("DOCUMENT_LIMIT_EXCEEDED",
                        "Maximum of " + maxDocsPerApplication + " active documents per application reached.");
            }

            // Lock & verify old association BEFORE inserting new metadata when replacing (prevents race!)
            String oldAssociationId = null;
            if (replacingDocumentId != null) {
                try (PreparedStatement ps = conn.prepareStatement("""
                        SELECT ad.id, ad.association_status, d.citizen_id
                        FROM application_documents ad
                        JOIN document_metadata d ON d.id = ad.document_id
                        WHERE ad.application_id = ? AND ad.document_id = ?
                        ORDER BY CASE WHEN ad.association_status = 'ACTIVE' THEN 0 ELSE 1 END
                        LIMIT 1
                        FOR UPDATE OF ad
                        """)) {
                    ps.setString(1, ctx.applicationId);
                    ps.setString(2, replacingDocumentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new NotFoundException("Original document association not found.");
                        }
                        if (!principal.isOwner(rs.getString("citizen_id"))) {
                            throw new ForbiddenException("Not authorized to replace another citizen's document.");
                        }
                        if (!"ACTIVE".equals(rs.getString("association_status"))) {
                            throw new ConflictException("REPLACEMENT_CONFLICT",
                                    "Original document was already replaced or detached concurrently.");
                        }
                        oldAssociationId = rs.getString("id");
                    }
                }
            }

            // Insert document_metadata (always UNVERIFIED — never auto-verified!)
            Instant now = Instant.now();
            Instant retentionUntil = now.plus(retentionDays, ChronoUnit.DAYS);
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO document_metadata (
                        id, document_reference, citizen_id, document_type, original_filename,
                        content_type, file_size, storage_provider, storage_key, checksum,
                        upload_status, verification_status, scan_status, scanned_at, scan_detail,
                        retention_until, uploaded_at, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UPLOADED', 'UNVERIFIED', ?, ?, ?, ?, NOW(), NOW())
                    """)) {
                ps.setString(1, docId);
                ps.setString(2, docRef);
                ps.setString(3, principal.userId());
                ps.setString(4, finalDocType);
                ps.setString(5, sanitizedFilename);
                ps.setString(6, detectedMime);
                ps.setLong(7, fileSize);
                ps.setString(8, storage.providerName());
                ps.setString(9, storageKey);
                ps.setString(10, checksumSha256);
                ps.setString(11, scan.status().name());
                ps.setTimestamp(12, Timestamp.from(now));
                ps.setString(13, scan.detail());
                ps.setTimestamp(14, Timestamp.from(retentionUntil));
                ps.executeUpdate();
            }
            maybeFail(VaultFailureStage.AFTER_METADATA_INSERT);

            // Atomically mark old association REPLACED and verify affected row count == 1!
            if (replacingDocumentId != null) {
                int updatedRows;
                try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE application_documents
                        SET association_status = 'REPLACED', replaced_at = NOW()
                        WHERE id = ? AND application_id = ? AND association_status = 'ACTIVE'
                        """)) {
                    ps.setString(1, oldAssociationId);
                    ps.setString(2, ctx.applicationId);
                    updatedRows = ps.executeUpdate();
                }
                if (updatedRows != 1) {
                    throw new ConflictException("REPLACEMENT_CONFLICT",
                            "Concurrent replacement detected; original document association is no longer ACTIVE.");
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE document_metadata SET replaced_by_document_id = ? WHERE id = ? AND citizen_id = ?
                        """)) {
                    ps.setString(1, docId);
                    ps.setString(2, replacingDocumentId);
                    ps.setString(3, principal.userId());
                    ps.executeUpdate();
                }
                insertDocHistory(conn, replacingDocumentId, ctx.applicationId, "REPLACED",
                        null, "REPLACED", principal.userId(), "CITIZEN",
                        "Replaced by new upload " + docRef, null);
            }

            // Insert active application_documents association
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO application_documents (
                        id, application_id, document_id, document_purpose, requirement_code,
                        association_status, attached_at, attached_by_user_id
                    ) VALUES (?, ?, ?, ?, ?, 'ACTIVE', NOW(), ?)
                    """)) {
                ps.setString(1, "ADOC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                ps.setString(2, ctx.applicationId);
                ps.setString(3, docId);
                ps.setString(4, reqCode);
                ps.setString(5, reqCode);
                ps.setString(6, principal.userId());
                ps.executeUpdate();
            }
            maybeFail(VaultFailureStage.AFTER_ASSOCIATION_INSERT);

            insertDocHistory(conn, docId, ctx.applicationId, replacingDocumentId != null ? "REPLACEMENT_UPLOADED" : "UPLOADED",
                    "PENDING", "UPLOADED", principal.userId(), "CITIZEN",
                    null, "scanner=" + scanner.scannerName());
            maybeFail(VaultFailureStage.AFTER_HISTORY_INSERT);

            insertExecutionEvent(conn, ctx.serviceRequestId, ctx.serviceOperationId, ctx.applicationId,
                    replacingDocumentId != null ? "DOCUMENT_REPLACED" : "DOCUMENT_UPLOADED",
                    "CITIZEN", principal.userId(),
                    Map.of("documentId", docId, "documentRef", docRef, "requirementCode", reqCode));

            insertAuditLog(conn, principal.userId(),
                    replacingDocumentId != null ? "DOCUMENT_REPLACED" : "DOCUMENT_UPLOADED",
                    "DOCUMENT", docId, "SUCCESS",
                    Map.of("applicationId", ctx.applicationId, "requirementCode", reqCode, "fileSize", fileSize, "contentType", detectedMime));
            maybeFail(VaultFailureStage.AFTER_AUDIT_INSERT);

            conn.commit();

            return new CitizenDocumentDto(
                    docId, docRef, ctx.applicationId, reqCode, finalDocType,
                    sanitizedFilename, detectedMime,
                    fileSize, checksumSha256,
                    "UPLOADED", scan.status().name(), "UNVERIFIED", "ACTIVE",
                    null, null, now.toString(), null
            );
        } catch (Exception e) {
            if (conn != null) {
                try { conn.rollback(); } catch (SQLException ignored) {}
            }
            if (storedOnDisk) {
                try {
                    storage.delete(storageKey);
                    log.info("Compensating cleanup deleted orphan object {}", storageKey);
                } catch (IOException cleanupErr) {
                    log.warn("Compensating cleanup failed for {}; leaving for orphan reconciler: {}", storageKey, cleanupErr.getMessage());
                }
            }
            if (e instanceof NotFoundException || e instanceof ForbiddenException || e instanceof BadRequestException
                    || e instanceof ConflictException || e instanceof UnprocessableException) {
                throw (RuntimeException) e;
            }
            throw new IllegalStateException("Failed to persist uploaded document metadata.", e);
        } finally {
            if (conn != null) {
                try { conn.setAutoCommit(true); conn.close(); } catch (SQLException ignored) {}
            }
        }
        } finally {
            if (validatedStream != null) {
                validatedStream.close();
            }
            uploadPermits.release();
        }
    }

    private String validateRequirementCode(String serviceCode, String operationType, String reqCode) {
        if (reqCode == null || reqCode.isBlank()) {
            throw new BadRequestException("requirementCode is required.");
        }
        List<DocumentRequirementDto> allowed = catalog.getDocumentRequirements(serviceCode, operationType, maxFileSizeBytes);
        for (DocumentRequirementDto req : allowed) {
            if (req.requirementCode().equalsIgnoreCase(reqCode)) {
                return req.requirementCode();
            }
        }
        throw new BadRequestException("Requirement code '" + reqCode + "' is not valid for " + serviceCode + " " + operationType + ".");
    }

    // ==================== STREAM DOWNLOAD / PREVIEW ====================

    public StreamableDocument streamForCitizen(String documentId, AuthPrincipal principal) {
        try (Connection conn = db.openConnection()) {
            String sql = """
                SELECT d.id, d.document_reference, d.citizen_id, d.original_filename, d.content_type,
                       d.file_size, d.checksum, d.storage_key, d.upload_status, d.deleted_at,
                       ad.application_id
                FROM document_metadata d
                LEFT JOIN application_documents ad ON ad.document_id = d.id AND ad.association_status = 'ACTIVE'
                WHERE d.id = ?
                LIMIT 1
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, documentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Document not found.");
                    if (!principal.isOwner(rs.getString("citizen_id"))) {
                        db.writeAuditLog(principal.userId(), "DOCUMENT_ACCESS_DENIED", "DOCUMENT", documentId, "FORBIDDEN", Map.of());
                        throw new ForbiddenException("Not authorized to access this document.");
                    }
                    if ("DELETED".equals(rs.getString("upload_status")) || rs.getTimestamp("deleted_at") != null) {
                        throw new NotFoundException("Document has been deleted.");
                    }
                    String storageKey = rs.getString("storage_key");
                    String appId = rs.getString("application_id");
                    db.writeAuditLog(principal.userId(), "DOCUMENT_DOWNLOADED", "DOCUMENT", documentId, "SUCCESS",
                            Map.of("applicationId", appId != null ? appId : "", "actorRole", "CITIZEN"));
                    InputStream is = storage.retrieve(storageKey);
                    return new StreamableDocument(
                            rs.getString("id"), rs.getString("document_reference"),
                            rs.getString("original_filename"), rs.getString("content_type"),
                            rs.getLong("file_size"), rs.getString("checksum"), storageKey, is
                    );
                }
            }
        } catch (IOException e) {
            throw new NotFoundException("Stored document binary not found.");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to retrieve document", e);
        }
    }

    public StreamableDocument streamForOperator(String documentId, String applicationId, AuthPrincipal principal) {
        try (Connection conn = db.openConnection()) {
            String sql = """
                SELECT d.id, d.document_reference, d.original_filename, d.content_type,
                       d.file_size, d.checksum, d.storage_key, d.upload_status, d.scan_status, d.deleted_at,
                       ad.application_id
                FROM application_documents ad
                JOIN document_metadata d ON d.id = ad.document_id
                WHERE d.id = ? AND (? IS NULL OR ? = '' OR ad.application_id = ?)
                ORDER BY CASE WHEN ad.association_status = 'ACTIVE' THEN 0 ELSE 1 END
                LIMIT 1
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, documentId);
                ps.setString(2, applicationId);
                ps.setString(3, applicationId);
                ps.setString(4, applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Document association not found.");
                    String appId = rs.getString("application_id");
                    ApplicationContext ctx = loadApplicationContext(conn, appId, false);
                    if (ctx == null) throw new NotFoundException("Associated application not found.");
                    verifyOperatorReadAccess(conn, principal, ctx);

                    if ("DELETED".equals(rs.getString("upload_status")) || rs.getTimestamp("deleted_at") != null) {
                        throw new NotFoundException("Document has been deleted.");
                    }
                    String storageKey = rs.getString("storage_key");
                    db.writeAuditLog(principal.userId(), "DOCUMENT_VIEWED_BY_OPERATOR", "DOCUMENT", documentId, "SUCCESS",
                            Map.of("applicationId", ctx.applicationId, "serviceCode", ctx.serviceCode));
                    InputStream is = storage.retrieve(storageKey);
                    return new StreamableDocument(
                            rs.getString("id"), rs.getString("document_reference"),
                            rs.getString("original_filename"), rs.getString("content_type"),
                            rs.getLong("file_size"), rs.getString("checksum"), storageKey, is
                    );
                }
            }
        } catch (IOException e) {
            throw new NotFoundException("Stored document binary not found.");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to retrieve operator document", e);
        }
    }

    // ==================== SOFT DELETE / DETACH ====================

    public Map<String, Object> deleteDocument(String documentId, String applicationId, AuthPrincipal principal) {
        Connection conn = null;
        try {
            conn = db.openConnection();
            conn.setAutoCommit(false);

            String ownerId;
            String storageKey;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT citizen_id, storage_key, upload_status FROM document_metadata WHERE id = ? FOR UPDATE")) {
                ps.setString(1, documentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Document not found.");
                    ownerId = rs.getString("citizen_id");
                    storageKey = rs.getString("storage_key");
                }
            }
            if (!principal.isOwner(ownerId)) {
                db.writeAuditLog(principal.userId(), "DOCUMENT_DELETE_DENIED", "DOCUMENT", documentId, "FORBIDDEN", Map.of());
                throw new ForbiddenException("Not authorized to delete another citizen's document.");
            }

            // Check whether any active non-DRAFT application still relies on this document
            String appCheckSql = """
                SELECT a.id, a.application_status
                FROM application_documents ad
                JOIN application_records a ON a.id = ad.application_id
                WHERE ad.document_id = ? AND ad.association_status = 'ACTIVE'
                  AND (? IS NULL OR ? = '' OR ad.application_id = ?)
                """;
            try (PreparedStatement ps = conn.prepareStatement(appCheckSql)) {
                ps.setString(1, documentId);
                ps.setString(2, applicationId);
                ps.setString(3, applicationId);
                ps.setString(4, applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String st = rs.getString("application_status");
                        if (!"DRAFT".equalsIgnoreCase(st)) {
                            throw new ConflictException("RETENTION_HOLD",
                                    "Document cannot be deleted while attached to an application in status " + st + ".");
                        }
                    }
                }
            }

            // Detach target association(s)
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE application_documents SET association_status = 'DETACHED'
                    WHERE document_id = ? AND association_status = 'ACTIVE'
                      AND (? IS NULL OR ? = '' OR application_id = ?)
                    """)) {
                ps.setString(1, documentId);
                ps.setString(2, applicationId);
                ps.setString(3, applicationId);
                ps.setString(4, applicationId);
                ps.executeUpdate();
            }

            // Soft-delete metadata only when zero other ACTIVE associations remain (safe reuse!)
            int remaining;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM application_documents WHERE document_id = ? AND association_status = 'ACTIVE'")) {
                ps.setString(1, documentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    remaining = rs.getInt(1);
                }
            }

            boolean softDeleted = false;
            if (remaining == 0) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE document_metadata SET upload_status = 'DELETED', deleted_at = NOW() WHERE id = ?")) {
                    ps.setString(1, documentId);
                    ps.executeUpdate();
                }
                softDeleted = true;
            }

            insertDocHistory(conn, documentId, applicationId, softDeleted ? "SOFT_DELETED" : "DETACHED",
                    "UPLOADED", softDeleted ? "DELETED" : "DETACHED", principal.userId(), "CITIZEN",
                    null, "remainingActiveLinks=" + remaining);
            insertAuditLog(conn, principal.userId(), softDeleted ? "DOCUMENT_SOFT_DELETED" : "DOCUMENT_DETACHED",
                    "DOCUMENT", documentId, "SUCCESS", Map.of("remainingActiveLinks", remaining));

            conn.commit();
            return Map.of("success", true, "documentId", documentId, "detached", true, "softDeleted", softDeleted,
                    "remainingActiveAssociations", remaining);
        } catch (RuntimeException e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw e;
        } catch (SQLException e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw new IllegalStateException("Failed to delete/detach document", e);
        } finally {
            if (conn != null) try { conn.setAutoCommit(true); conn.close(); } catch (SQLException ignored) {}
        }
    }

    // ==================== OPERATOR LIST & VERIFY / REJECT ====================

    public List<OperatorDocumentDto> listOperatorDocuments(String applicationId, AuthPrincipal principal) {
        try (Connection conn = db.openConnection()) {
            ApplicationContext ctx = loadApplicationContext(conn, applicationId, false);
            if (ctx == null) throw new NotFoundException("Application not found.");
            verifyOperatorReadAccess(conn, principal, ctx);

            String sql = """
                SELECT d.id, d.document_reference, ad.application_id, ad.requirement_code, d.document_type,
                       d.original_filename, d.content_type, d.file_size, d.checksum, d.storage_provider,
                       d.upload_status, d.scan_status, d.scan_detail, d.verification_status, ad.association_status,
                       d.rejection_reason, d.internal_remarks, d.verified_by_operator_id, d.replaced_by_document_id,
                       d.uploaded_at, d.scanned_at, d.verified_at
                FROM application_documents ad
                JOIN document_metadata d ON d.id = ad.document_id
                WHERE ad.application_id = ?
                ORDER BY CASE WHEN ad.association_status = 'ACTIVE' THEN 0 ELSE 1 END, ad.attached_at DESC
                """;
            List<OperatorDocumentDto> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, ctx.applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapOperatorDoc(rs));
                    }
                }
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to list operator application documents", e);
        }
    }

    public OperatorDocumentDto verifyDocument(String documentId, DocumentVerificationRequest req, AuthPrincipal principal) {
        return transitionVerification(documentId, "VERIFIED", req, principal);
    }

    public OperatorDocumentDto rejectDocument(String documentId, DocumentVerificationRequest req, AuthPrincipal principal) {
        String citizenReason = req != null ? firstNonBlank(req.reason(), req.remarks()) : "";
        if (citizenReason.isBlank()) {
            throw new BadRequestException("A citizen-visible rejection reason is required.");
        }
        return transitionVerification(documentId, "REJECTED", req, principal);
    }

    private OperatorDocumentDto transitionVerification(String documentId,
                                                       String targetStatus,
                                                       DocumentVerificationRequest req,
                                                       AuthPrincipal principal) {
        String requestedAppId = req != null ? req.applicationId() : null;
        String citizenReason = req != null ? firstNonBlank(req.reason(), req.remarks()) : "";
        String internalRemarks = req != null && req.internalRemarks() != null ? req.internalRemarks().trim() : "";

        Connection conn = null;
        try {
            conn = db.openConnection();
            conn.setAutoCommit(false);

            // Resolve associated application
            String appId;
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT application_id FROM application_documents
                    WHERE document_id = ? AND association_status = 'ACTIVE'
                      AND (? IS NULL OR ? = '' OR application_id = ?)
                    LIMIT 1
                    """)) {
                ps.setString(1, documentId);
                ps.setString(2, requestedAppId);
                ps.setString(3, requestedAppId);
                ps.setString(4, requestedAppId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Active document association not found.");
                    appId = rs.getString("application_id");
                }
            }

            // Canonical lock order: application_records -> user_accounts -> operator_service_assignments
            ApplicationContext ctx = loadApplicationContext(conn, appId, true);
            if (ctx == null) throw new NotFoundException("Associated application not found.");
            verifyOperatorMutationAccess(conn, principal, ctx, "VERIFY_DOCUMENTS");

            String prevStatus;
            String scanStatus;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT verification_status, scan_status, upload_status FROM document_metadata WHERE id = ? FOR UPDATE")) {
                ps.setString(1, documentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Document not found.");
                    if ("DELETED".equals(rs.getString("upload_status"))) {
                        throw new ConflictException("DOCUMENT_DELETED", "Cannot verify a deleted document.");
                    }
                    prevStatus = rs.getString("verification_status");
                    scanStatus = rs.getString("scan_status");
                }
            }

            // Fail closed: operators may NOT verify quarantined or scan-failed files
            if ("VERIFIED".equals(targetStatus) && !"CLEAN".equals(scanStatus)) {
                throw new ConflictException("DOCUMENT_QUARANTINED",
                        "Document cannot be verified while scan status is " + scanStatus + ".");
            }

            String savedRejectionReason = "REJECTED".equals(targetStatus) ? citizenReason : null;
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE document_metadata
                    SET verification_status = ?,
                        verified_by_operator_id = ?,
                        verified_at = NOW(),
                        rejection_reason = ?,
                        internal_remarks = ?
                    WHERE id = ?
                    """)) {
                ps.setString(1, targetStatus);
                ps.setString(2, principal.userId());
                ps.setString(3, savedRejectionReason);
                ps.setString(4, internalRemarks.isBlank() ? null : internalRemarks);
                ps.setString(5, documentId);
                ps.executeUpdate();
            }

            insertDocHistory(conn, documentId, ctx.applicationId,
                    "VERIFIED".equals(targetStatus) ? "DOCUMENT_VERIFIED" : "DOCUMENT_REJECTED",
                    prevStatus, targetStatus, principal.userId(),
                    principal.isAdmin() ? "ADMIN" : "OPERATOR",
                    savedRejectionReason, internalRemarks.isBlank() ? null : internalRemarks);

            insertExecutionEvent(conn, ctx.serviceRequestId, ctx.serviceOperationId, ctx.applicationId,
                    "VERIFIED".equals(targetStatus) ? "DOCUMENT_VERIFIED" : "DOCUMENT_REJECTED",
                    principal.isAdmin() ? "ADMIN" : "OPERATOR", principal.userId(),
                    Map.of("documentId", documentId, "verificationStatus", targetStatus));

            insertAuditLog(conn, principal.userId(),
                    "VERIFIED".equals(targetStatus) ? "DOCUMENT_VERIFIED" : "DOCUMENT_REJECTED",
                    "DOCUMENT", documentId, "SUCCESS",
                    Map.of("applicationId", ctx.applicationId, "serviceCode", ctx.serviceCode, "newStatus", targetStatus));

            OperatorDocumentDto updated;
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT d.id, d.document_reference, ad.application_id, ad.requirement_code, d.document_type,
                           d.original_filename, d.content_type, d.file_size, d.checksum, d.storage_provider,
                           d.upload_status, d.scan_status, d.scan_detail, d.verification_status, ad.association_status,
                           d.rejection_reason, d.internal_remarks, d.verified_by_operator_id, d.replaced_by_document_id,
                           d.uploaded_at, d.scanned_at, d.verified_at
                    FROM application_documents ad
                    JOIN document_metadata d ON d.id = ad.document_id
                    WHERE d.id = ? AND ad.application_id = ?
                    LIMIT 1
                    """)) {
                ps.setString(1, documentId);
                ps.setString(2, ctx.applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    updated = mapOperatorDoc(rs);
                }
            }

            conn.commit();
            return updated;
        } catch (RuntimeException e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw e;
        } catch (SQLException e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw new IllegalStateException("Failed to update document verification status", e);
        } finally {
            if (conn != null) try { conn.setAutoCommit(true); conn.close(); } catch (SQLException ignored) {}
        }
    }

    // ==================== AUTHORIZATION HELPERS ====================

    private void verifyOperatorReadAccess(Connection conn, AuthPrincipal principal, ApplicationContext ctx) throws SQLException {
        if (principal.isAdmin()) return;
        if (!principal.isOperator()) {
            throw new ForbiddenException("Operator role required.");
        }
        String accountStatus;
        try (PreparedStatement ps = conn.prepareStatement("SELECT account_status FROM user_accounts WHERE citizen_id = ?")) {
            ps.setString(1, principal.userId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new ForbiddenException("Account not found.");
                accountStatus = rs.getString("account_status");
            }
        }
        if (!"ACTIVE".equalsIgnoreCase(accountStatus)) {
            throw new ForbiddenException("Operator account is not active.");
        }
        if (!hasActiveServicePermission(conn, principal.userId(), ctx.serviceCode, "VIEW_APPLICATIONS", false)) {
            throw new ForbiddenException("No active assignment for service " + ctx.serviceCode + ".");
        }
    }

    private void verifyOperatorMutationAccess(Connection conn, AuthPrincipal principal, ApplicationContext ctx, String requiredPerm) throws SQLException {
        // Lock user_accounts row in canonical order
        String accountStatus;
        try (PreparedStatement ps = conn.prepareStatement("SELECT account_status FROM user_accounts WHERE citizen_id = ? FOR UPDATE")) {
            ps.setString(1, principal.userId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new ForbiddenException("Account not found.");
                accountStatus = rs.getString("account_status");
            }
        }
        if (!"ACTIVE".equalsIgnoreCase(accountStatus)) {
            throw new ForbiddenException("Account is not active.");
        }

        // Enforce claim ownership (admins must also explicitly reassign/take over — no silent bypass!)
        if (ctx.assignedOperatorId != null && !ctx.assignedOperatorId.isBlank() && !ctx.assignedOperatorId.equals(principal.userId())) {
            throw new ConflictException("CLAIM_OWNERSHIP_CONFLICT",
                    "Application is currently claimed by another operator (" + ctx.assignedOperatorId + ").");
        }

        if (principal.isAdmin()) return;
        if (!principal.isOperator()) {
            throw new ForbiddenException("Operator role required.");
        }
        if (!hasActiveServicePermission(conn, principal.userId(), ctx.serviceCode, requiredPerm, true)) {
            throw new ForbiddenException("Missing active assignment or permission '" + requiredPerm + "' for service " + ctx.serviceCode + ".");
        }
    }

    private boolean hasActiveServicePermission(Connection conn, String operatorId, String serviceCode, String perm, boolean forUpdate) throws SQLException {
        String sql = "SELECT permissions FROM operator_service_assignments WHERE operator_id = ? AND service_code = ? AND active = TRUE"
                + (forUpdate ? " FOR UPDATE" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operatorId);
            ps.setString(2, serviceCode);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                String raw = rs.getString("permissions");
                if (raw == null) return false;
                for (String token : raw.split(",")) {
                    if (token.trim().equalsIgnoreCase(perm)) return true;
                }
                return false;
            }
        }
    }

    // ==================== DB HELPERS ====================

    private record ApplicationContext(
            String applicationId,
            String serviceRequestId,
            String serviceOperationId,
            String citizenId,
            String serviceCode,
            String operationType,
            String applicationStatus,
            String assignedOperatorId
    ) {}

    private ApplicationContext loadApplicationContext(Connection conn, String appIdOrRef, boolean forUpdate) throws SQLException {
        String sql = """
            SELECT a.id, o.service_request_id, a.service_operation_id, r.citizen_id, a.service_code,
                   a.application_status, a.assigned_operator_id, o.operation_type
            FROM application_records a
            JOIN service_operations o ON o.id = a.service_operation_id
            JOIN service_requests r ON r.id = o.service_request_id
            WHERE a.id = ? OR a.application_reference = ?
            """ + (forUpdate ? " FOR UPDATE OF a" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, appIdOrRef);
            ps.setString(2, appIdOrRef);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new ApplicationContext(
                        rs.getString("id"), rs.getString("service_request_id"),
                        rs.getString("service_operation_id"), rs.getString("citizen_id"),
                        rs.getString("service_code"), rs.getString("operation_type"),
                        rs.getString("application_status"), rs.getString("assigned_operator_id")
                );
            }
        }
    }

    private int countActiveAssociations(Connection conn, String applicationId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM application_documents WHERE application_id = ? AND association_status = 'ACTIVE'")) {
            ps.setString(1, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private void insertDocHistory(Connection conn, String docId, String appId, String action,
                                  String prevStatus, String newStatus, String actorId, String actorRole,
                                  String citizenReason, String internalRemarks) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO document_verification_history (
                    id, document_id, application_id, action, previous_status, new_status,
                    actor_id, actor_role, citizen_reason, internal_remarks, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """)) {
            ps.setString(1, "DVH-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, docId);
            ps.setString(3, appId);
            ps.setString(4, action);
            ps.setString(5, prevStatus);
            ps.setString(6, newStatus);
            ps.setString(7, actorId);
            ps.setString(8, actorRole);
            ps.setString(9, citizenReason);
            ps.setString(10, internalRemarks);
            ps.executeUpdate();
        }
    }

    private void insertExecutionEvent(Connection conn, String reqId, String opId, String appId,
                                      String eventType, String actorType, String actorId,
                                      Map<String, Object> data) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO application_execution_events (
                    id, service_request_id, service_operation_id, application_id,
                    event_type, actor_type, actor_id, event_data, occurred_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """)) {
            ps.setString(1, "EVT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, reqId);
            ps.setString(3, opId);
            ps.setString(4, appId);
            ps.setString(5, eventType);
            ps.setString(6, actorType);
            ps.setString(7, actorId);
            try {
                ps.setString(8, mapper.writeValueAsString(data));
            } catch (Exception e) {
                ps.setString(8, "{}");
            }
            ps.executeUpdate();
        }
    }

    private void insertAuditLog(Connection conn, String actorId, String eventType, String entityType,
                                String entityId, String outcome, Map<String, Object> metadata) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO audit_logs (
                    id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata
                ) VALUES (?, ?, ?, ?, ?, NOW(), ?, ?)
                """)) {
            ps.setString(1, "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, actorId);
            ps.setString(3, eventType);
            ps.setString(4, entityType);
            ps.setString(5, entityId);
            ps.setString(6, outcome);
            try {
                ps.setString(7, mapper.writeValueAsString(metadata));
            } catch (Exception e) {
                ps.setString(7, "{}");
            }
            ps.executeUpdate();
        }
    }

    private void maybeFail(VaultFailureStage stage) {
        if (this.failureHook == stage) {
            throw new IllegalStateException("Injected vault failure at stage " + stage);
        }
    }

    private CitizenDocumentDto mapCitizenDoc(ResultSet rs) throws SQLException {
        return new CitizenDocumentDto(
                rs.getString("id"), rs.getString("document_reference"),
                rs.getString("application_id"), rs.getString("requirement_code"),
                rs.getString("document_type"), rs.getString("original_filename"),
                rs.getString("content_type"), rs.getLong("file_size"),
                rs.getString("checksum"), rs.getString("upload_status"),
                rs.getString("scan_status"), rs.getString("verification_status"),
                rs.getString("association_status"), rs.getString("rejection_reason"),
                rs.getString("replaced_by_document_id"),
                ts(rs.getTimestamp("uploaded_at")), ts(rs.getTimestamp("verified_at"))
        );
    }

    private OperatorDocumentDto mapOperatorDoc(ResultSet rs) throws SQLException {
        return new OperatorDocumentDto(
                rs.getString("id"), rs.getString("document_reference"),
                rs.getString("application_id"), rs.getString("requirement_code"),
                rs.getString("document_type"), rs.getString("original_filename"),
                rs.getString("content_type"), rs.getLong("file_size"),
                rs.getString("checksum"), rs.getString("storage_provider"),
                rs.getString("upload_status"), rs.getString("scan_status"),
                rs.getString("scan_detail"), rs.getString("verification_status"),
                rs.getString("association_status"), rs.getString("rejection_reason"),
                rs.getString("internal_remarks"), rs.getString("verified_by_operator_id"),
                rs.getString("replaced_by_document_id"),
                ts(rs.getTimestamp("uploaded_at")), ts(rs.getTimestamp("scanned_at")),
                ts(rs.getTimestamp("verified_at"))
        );
    }

    private String ts(Timestamp t) {
        return t != null ? t.toInstant().toString() : null;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return "";
    }
}
