package ai.samanvay.orchestrator.vault;

import ai.samanvay.common.domain.VaultDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.TrustedServiceCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 7.2 — Secure Document Vault unit, storage, and real PostgreSQL integration tests.
 */
class Phase72DocumentVaultPostgresIntegrationTests {

    @TempDir
    Path tempDir;

    private SamanvayDatabaseService db;
    private LocalPrivateDocumentStorageProvider storage;
    private DocumentVaultService vault;
    private String suffix;

    private String citA;
    private String citB;
    private String oprA;
    private String oprB;
    private String reqId;
    private String opId;
    private String appId;

    private static byte[] validPdf() {
        return "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n3 0 obj << /Type /Page /Parent 2 0 R >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n"
                .getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] validPng() throws Exception {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    @BeforeEach
    void setUp() throws Exception {
        String url = System.getenv().getOrDefault("QA_DB_URL", "");
        String user = System.getenv().getOrDefault("QA_DB_USER", "postgres");
        String pass = System.getenv().getOrDefault("QA_DB_PASSWORD", "");
        boolean requireIt = "true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"));

        if (url.isBlank()) {
            if (requireIt) {
                fail("REQUIRE_POSTGRES_IT=true but QA_DB_URL is not configured.");
            }
            assumeTrue(false, "QA_DB_URL not set; skipping PostgreSQL integration test.");
        }

        ObjectMapper mapper = new ObjectMapper();
        CitizenJwtService jwt = new CitizenJwtService(
                "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==",
                "samanvay-ai", 900L, 604800L, false, mapper);
        db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, mapper);
        db.init();

        storage = new LocalPrivateDocumentStorageProvider(tempDir.resolve("vault"));
        vault = new DocumentVaultService(db, new TrustedServiceCatalog(), mapper,
                storage, new MalwareScannerProvider.LocalDevEicarScanner(),
                5 * 1024 * 1024L, 12, 365);

        suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        citA = "CIT-V72A-" + suffix;
        citB = "CIT-V72B-" + suffix;
        oprA = "OPR-V72A-" + suffix;
        oprB = "OPR-V72B-" + suffix;
        reqId = "SR-V72-" + suffix;
        opId = "OP-V72-" + suffix;
        appId = "APP-V72-" + suffix;

        try (Connection conn = db.openConnection()) {
            seedUser(conn, citA, citA.toLowerCase() + "@test.local", "CITIZEN");
            seedUser(conn, citB, citB.toLowerCase() + "@test.local", "CITIZEN");
            seedUser(conn, oprA, oprA.toLowerCase() + "@test.local", "OPERATOR");
            seedUser(conn, oprB, oprB.toLowerCase() + "@test.local", "OPERATOR");

            String admId = "ADM-V72-" + suffix;
            seedUser(conn, admId, admId.toLowerCase() + "@test.local", "ADMIN");
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by)
                    VALUES (?, ?, 'AADHAAR', 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS,UPDATE_STATUS', TRUE, ?)
                    """)) {
                ps.setString(1, "ASG-V72-" + suffix);
                ps.setString(2, oprA);
                ps.setString(3, admId);
                ps.executeUpdate();
            }

            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status)
                    VALUES (?, ?, ?, 'TEST_VAULT', 'Phase 7.2 test request', 'WEB', 'CREATED')
                    """)) {
                ps.setString(1, reqId);
                ps.setString(2, "SREF-" + suffix);
                ps.setString(3, citA);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status)
                    VALUES (?, ?, ?, 'AADHAAR', 'ADDRESS_UPDATE', 'CREATED')
                    """)) {
                ps.setString(1, opId);
                ps.setString(2, "OREF-" + suffix);
                ps.setString(3, reqId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status)
                    VALUES (?, ?, ?, 'AADHAAR', 'DRAFT')
                    """)) {
                ps.setString(1, appId);
                ps.setString(2, "AREF-" + suffix);
                ps.setString(3, opId);
                ps.executeUpdate();
            }
        }
    }

    private void seedUser(Connection conn, String id, String email, String role) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo)
                VALUES (?, ?, ?, 'x', '', 'ACTIVE', 'BCRYPT')
                """)) {
            ps.setString(1, id);
            ps.setString(2, email);
            ps.setString(3, "Synthetic " + role);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?")) {
            ps.setString(1, id);
            ps.setString(2, role);
            ps.executeUpdate();
        }
    }

    private AuthPrincipal principal(String id, String role) {
        return new AuthPrincipal(id, id.toLowerCase() + "@test.local", "Synthetic " + role, Set.of(role), "sid-" + id, "samanvay-ai", 9999999999L);
    }

    @Test
    void testValidatorAndStoragePathTraversalAndScannerFailClosed() throws Exception {
        FileContentValidator validator = new FileContentValidator(5 * 1024 * 1024L, 50, 8192);

        // Valid PDF & PNG accepted
        assertEquals("application/pdf", validator.validate(validPdf(), "../../evil.pdf").detectedContentType());
        assertEquals("evil.pdf", validator.validate(validPdf(), "../../evil.pdf").sanitizedFilename());
        assertEquals("image/png", validator.validate(validPng(), "photo.png").detectedContentType());

        // Empty & spoofed EXE renamed .pdf rejected
        assertThrows(FileContentValidator.InvalidFileException.class, () -> validator.validate(new byte[0], "empty.pdf"));
        assertThrows(FileContentValidator.InvalidFileException.class, () -> validator.validate("MZ\u0090\u0000fake".getBytes(), "fake.pdf"));

        // Malformed PDF missing %%EOF & JS active PDF rejected
        assertThrows(FileContentValidator.InvalidFileException.class, () -> validator.validate("%PDF-1.4\nno trailer".getBytes(), "bad.pdf"));
        assertThrows(FileContentValidator.InvalidFileException.class, () -> validator.validate("%PDF-1.4\n/JavaScript (alert(1))\n%%EOF".getBytes(), "js.pdf"));

        // Path traversal rejected by LocalPrivateDocumentStorageProvider
        assertThrows(SecurityException.class, () -> storage.store("../escape.bin", new ByteArrayInputStream(validPdf()), validPdf().length, "application/pdf"));
        assertThrows(SecurityException.class, () -> storage.retrieve("vault/../../secret"));

        // EICAR detected & FailClosedScanner returns SCAN_FAILED
        var eicarScan = new MalwareScannerProvider.LocalDevEicarScanner()
                .scan("X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*".getBytes(StandardCharsets.US_ASCII));
        assertEquals(MalwareScannerProvider.ScanStatus.INFECTED, eicarScan.status());
        var failScan = new MalwareScannerProvider.FailClosedScanner("clamd down").scan(validPdf());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED, failScan.status());
    }

    @Test
    void testUploadAccessControlReplacementRejectionAndNoInternalLeak() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");
        AuthPrincipal pB = principal(citB, "CITIZEN");
        AuthPrincipal opA = principal(oprA, "OPERATOR");
        AuthPrincipal opB = principal(oprB, "OPERATOR");

        // 1. Citizen A uploads valid PDF (always starts UNVERIFIED)
        CitizenDocumentDto uploaded = vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "utility-bill.pdf", validPdf());
        assertEquals("UNVERIFIED", uploaded.verificationStatus());
        assertEquals("CLEAN", uploaded.scanStatus());
        assertEquals("ACTIVE", uploaded.associationStatus());

        // 2. Citizen A can stream own document
        try (var stream = vault.streamForCitizen(uploaded.id(), pA).stream()) {
            assertArrayEquals(validPdf(), stream.readAllBytes());
        }

        // 3. Cross-citizen B blocked everywhere
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.listCitizenDocuments(appId, pB));
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.streamForCitizen(uploaded.id(), pB));
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.uploadDocument(appId, pB, "ADDRESS_PROOF", "ADDRESS_PROOF", "x.pdf", validPdf()));
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.deleteDocument(uploaded.id(), appId, pB));

        // 4. Unassigned operator B blocked; assigned operator A succeeds
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.listOperatorDocuments(appId, opB));
        assertThrows(DocumentVaultService.ForbiddenException.class, () -> vault.streamForOperator(uploaded.id(), appId, opB));
        assertEquals(1, vault.listOperatorDocuments(appId, opA).size());

        // 5. Operator A rejects with separate citizen reason & internal note
        OperatorDocumentDto rejected = vault.rejectDocument(uploaded.id(),
                new DocumentVerificationRequest(null, "Utility bill is older than 3 months", "INTERNAL-SECRET-NOTE-99", appId), opA);
        assertEquals("REJECTED", rejected.verificationStatus());
        assertEquals("INTERNAL-SECRET-NOTE-99", rejected.internalRemarks());

        // Citizen DTO MUST expose citizen reason and NEVER internal remarks!
        List<CitizenDocumentDto> citizenDocs = vault.listCitizenDocuments(appId, pA);
        assertEquals(1, citizenDocs.size());
        assertEquals("Utility bill is older than 3 months", citizenDocs.get(0).rejectionReason());

        // 6. Replacement preserves old document & history
        CitizenDocumentDto replacement = vault.replaceDocument(uploaded.id(), appId, pA, "fresh-bill.png", validPng());
        assertEquals("UNVERIFIED", replacement.verificationStatus());
        assertEquals("image/png", replacement.contentType());
        assertEquals(2, vault.listCitizenDocuments(appId, pA).size());

        // 7. Operator verifies replacement — parent application MUST remain DRAFT (never auto-approved!)
        OperatorDocumentDto verified = vault.verifyDocument(replacement.id(),
                new DocumentVerificationRequest(null, null, "Checked manually", appId), opA);
        assertEquals("VERIFIED", verified.verificationStatus());
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT application_status FROM application_records WHERE id = ?")) {
            ps.setString(1, appId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals("DRAFT", rs.getString(1));
            }
        }
    }

    @Test
    void testFailureInjectionRollsBackDatabaseAndCleansUpStoredFile() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");

        for (DocumentVaultService.VaultFailureStage stage : List.of(
                DocumentVaultService.VaultFailureStage.AFTER_METADATA_INSERT,
                DocumentVaultService.VaultFailureStage.AFTER_ASSOCIATION_INSERT,
                DocumentVaultService.VaultFailureStage.AFTER_HISTORY_INSERT,
                DocumentVaultService.VaultFailureStage.AFTER_AUDIT_INSERT)) {
            vault.setFailureHook(stage);
            assertThrows(IllegalStateException.class,
                    () -> vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "rollback.pdf", validPdf()));
        }
        vault.setFailureHook(DocumentVaultService.VaultFailureStage.NONE);

        // Zero DB rows persisted and zero orphan files left in vault dir!
        assertEquals(0, vault.listCitizenDocuments(appId, pA).size());
        long filesRemaining = Files.walk(storage.getRootDir()).filter(Files::isRegularFile).count();
        assertEquals(0L, filesRemaining, "Compensating cleanup must delete all orphan files on DB rollback");
    }

    @Test
    void testScanFailureFailsClosedAndRetentionHoldBlocksNonDraftDelete() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");

        DocumentVaultService failScanVault = new DocumentVaultService(
                db, new TrustedServiceCatalog(), new ObjectMapper(),
                storage, new MalwareScannerProvider.FailClosedScanner("scanner offline"),
                5 * 1024 * 1024L, 12, 365);

        assertThrows(DocumentVaultService.UnprocessableException.class,
                () -> failScanVault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "ok.pdf", validPdf()));
        assertEquals(0, vault.listCitizenDocuments(appId, pA).size());

        // Upload valid doc, transition app to SUBMITTED -> retention hold blocks deletion
        CitizenDocumentDto doc = vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "hold.pdf", validPdf());
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE application_records SET application_status = 'SUBMITTED' WHERE id = ?")) {
            ps.setString(1, appId);
            ps.executeUpdate();
        }
        assertThrows(DocumentVaultService.ConflictException.class, () -> vault.deleteDocument(doc.id(), appId, pA));
    }

    @Test
    void testTrustedRequirementEnforcementAndClientDocumentTypeIgnored() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");

        // Unknown requirement code rejected
        assertThrows(DocumentVaultService.BadRequestException.class,
                () -> vault.uploadDocument(appId, pA, "MADE_UP_REQUIREMENT", "MADE_UP", "doc.pdf", validPdf()));

        // Requirement code from PAN rejected for AADHAAR ADDRESS_UPDATE
        assertThrows(DocumentVaultService.BadRequestException.class,
                () -> vault.uploadDocument(appId, pA, "PAN_SUPPORTING_DOCUMENT", "PAN_SUPPORTING_DOCUMENT", "doc.pdf", validPdf()));

        // Client-supplied documentType is ignored; stored documentType matches trusted requirementCode
        CitizenDocumentDto ok = vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "EVIL_SPOOFED_TYPE", "addr.pdf", validPdf());
        assertEquals("ADDRESS_PROOF", ok.requirementCode());
        assertEquals("ADDRESS_PROOF", ok.documentType());
    }

    @Test
    void testProdProfileRefusesDevScannerAndClamAvProtocolHandling() throws Exception {
        // Production profile refuses LOCAL_DEV_EICAR and LOCAL_PRIVATE
        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("production");
        assertThrows(IllegalStateException.class, () -> new DocumentVaultService(
                db, new TrustedServiceCatalog(), new ObjectMapper(), prodEnv,
                "LOCAL_PRIVATE", tempDir.resolve("p").toString(), "", "", "",
                5 * 1024 * 1024L, 12, 50, 8192, 16_000_000L, 365,
                "LOCAL_DEV_EICAR", "127.0.0.1", 3310, 1000));

        // Phase 7.7 (F-76-03): Unknown storage provider & unconfigured S3 MUST fail startup (zero silent fallback!)
        MockEnvironment devEnv = new MockEnvironment();
        assertThrows(IllegalStateException.class, () -> new DocumentVaultService(
                db, new TrustedServiceCatalog(), new ObjectMapper(), devEnv,
                "UNKNOWN_TYPO_PROVIDER", tempDir.resolve("u").toString(), "", "", "",
                5 * 1024 * 1024L, 12, 50, 8192, 16_000_000L, 365,
                "FAIL_CLOSED", "127.0.0.1", 3310, 1000));
        assertThrows(IllegalStateException.class, () -> new DocumentVaultService(
                db, new TrustedServiceCatalog(), new ObjectMapper(), devEnv,
                "S3_COMPATIBLE", tempDir.resolve("s3").toString(), "", "", "",
                5 * 1024 * 1024L, 12, 50, 8192, 16_000_000L, 365,
                "FAIL_CLOSED", "127.0.0.1", 3310, 1000));

        // Unavailable port fails closed
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED,
                new MalwareScannerProvider.ClamAvScanner("127.0.0.1", 1, 500).scan(validPdf()).status());

        // Mock ClamAV replies: OK, FOUND, malformed, timeout
        assertEquals(MalwareScannerProvider.ScanStatus.CLEAN, runMockClamAv("stream: OK\n", 0).status());
        assertEquals(MalwareScannerProvider.ScanStatus.INFECTED, runMockClamAv("stream: Eicar-Test-Signature FOUND\n", 0).status());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED, runMockClamAv("GARBAGE_RESPONSE\n", 0).status());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED, runMockClamAv("stream: OK\n", 1500).status());
    }

    private MalwareScannerProvider.ScanResult runMockClamAv(String reply, int delayMs) throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService ex = Executors.newSingleThreadExecutor();
            ex.submit(() -> {
                try (Socket s = server.accept()) {
                    var in = s.getInputStream();
                    byte[] drain = new byte[1024];
                    // drain briefly until zINSTREAM ends or socket closes
                    in.read(drain);
                    if (delayMs > 0) Thread.sleep(delayMs);
                    OutputStream out = s.getOutputStream();
                    out.write(reply.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (Exception ignored) {}
            });
            try {
                return new MalwareScannerProvider.ClamAvScanner("127.0.0.1", port, 600).scan(validPdf());
            } finally {
                ex.shutdownNow();
            }
        }
    }

    @Test
    void testStreamSizeLimitAndImagePixelBombProtection() throws Exception {
        FileContentValidator smallValidator = new FileContentValidator(50L, 50, 8192, 100L);
        assertThrows(FileContentValidator.InvalidFileException.class,
                () -> smallValidator.validateStream(new ByteArrayInputStream(validPdf()), "big.pdf"));

        // 16x16 = 256 pixels > maxImagePixels (100) rejected BEFORE decoding!
        assertThrows(FileContentValidator.InvalidFileException.class,
                () -> smallValidator.validate(validPng(), "bomb.png"));

        // Valid PNG with normal limit re-encodes cleanly
        FileContentValidator normal = new FileContentValidator(5 * 1024 * 1024L, 50, 8192, 16_000_000L);
        FileContentValidator.ValidatedFile img = normal.validateStream(new ByteArrayInputStream(validPng()), "ok.png");
        assertEquals("image/png", img.detectedContentType());
        assertTrue(img.fileSize() > 0);
    }

    @Test
    void testConcurrentReplacementsAllowExactlyOneActiveReplacement() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");
        CitizenDocumentDto orig = vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "v1.pdf", validPdf());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        Callable<Void> task = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                vault.replaceDocument(orig.id(), appId, pA, "v2.pdf", validPdf());
                successes.incrementAndGet();
            } catch (DocumentVaultService.ConflictException e) {
                conflicts.incrementAndGet();
            }
            return null;
        };

        Future<Void> f1 = pool.submit(task);
        Future<Void> f2 = pool.submit(task);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        f1.get(15, TimeUnit.SECONDS);
        f2.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, successes.get(), "Exactly one concurrent replacement must succeed");
        assertEquals(1, conflicts.get(), "The losing concurrent replacement must return ConflictException");

        long activeCount = vault.listCitizenDocuments(appId, pA).stream()
                .filter(d -> "ACTIVE".equals(d.associationStatus())).count();
        assertEquals(1L, activeCount, "Only one ACTIVE association may exist after concurrent replacements");
    }

    @Test
    void testOrphanReconcilerGracePeriodAndMissingMetadataDetection() throws Exception {
        AuthPrincipal pA = principal(citA, "CITIZEN");
        VaultOrphanReconciler reconciler = new VaultOrphanReconciler(db, storage);

        // 1. Upload valid doc and delete its physical file -> reported in missingObjectsForMetadata
        CitizenDocumentDto doc = vault.uploadDocument(appId, pA, "ADDRESS_PROOF", "ADDRESS_PROOF", "real.pdf", validPdf());
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT storage_key FROM document_metadata WHERE id = ?")) {
            ps.setString(1, doc.id());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                storage.delete(rs.getString(1));
            }
        }

        // 2. Create a recent orphan file (within grace period) -> must be skipped
        String recentKey = "vault/" + citA + "/" + UUID.randomUUID();
        storage.store(recentKey, new ByteArrayInputStream(validPdf()), validPdf().length, "application/pdf");

        // 3. Create an old orphan file (past grace period) -> must be deleted
        String oldKey = "vault/" + citA + "/" + UUID.randomUUID();
        storage.store(oldKey, new ByteArrayInputStream(validPdf()), validPdf().length, "application/pdf");
        Files.setLastModifiedTime(storage.resolveSafe(oldKey), FileTime.from(Instant.now().minus(Duration.ofHours(3))));

        // 4. Create a non-vault filename -> must never be touched
        Files.write(storage.getRootDir().resolve("vault").resolve("keep-me.txt"), "safe".getBytes());

        var report = reconciler.reconcile(Duration.ofMinutes(60));
        assertEquals(1, report.deletedOrphanObjects());
        assertEquals(1, report.skippedWithinGracePeriod());
        assertTrue(report.missingObjectsForMetadata().contains(doc.id()));
        assertFalse(storage.exists(oldKey));
        assertTrue(storage.exists(recentKey));
        assertTrue(Files.exists(storage.getRootDir().resolve("vault").resolve("keep-me.txt")));
    }
}
