package ai.samanvay.orchestrator.vault;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.TrustedServiceCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 7.8 PostgreSQL integration tests for:
 * - F-76-06: Bounded streaming document validation, scanning, SHA-256 integrity, and concurrency limits.
 * - F-76-07: Scheduled orphan reconciliation, advisory-lock multi-instance exclusion, grace period, and idempotency.
 */
class Phase78VaultStreamingAndReconciliationTests {

    private SamanvayDatabaseService db;
    private TrustedServiceCatalog catalog;
    private ObjectMapper mapper;
    private Path storageRoot;
    private LocalPrivateDocumentStorageProvider storage;
    private String sfx;
    private String citId, admId, reqId, opId, appId;

    @BeforeEach
    void setUp() throws Exception {
        String url = System.getenv().getOrDefault("QA_DB_URL", "");
        String user = System.getenv().getOrDefault("QA_DB_USER", "postgres");
        String pass = System.getenv().getOrDefault("QA_DB_PASSWORD", "");
        boolean requireIt = "true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"));

        if (url.isBlank()) {
            if (requireIt) fail("REQUIRE_POSTGRES_IT=true but QA_DB_URL is not configured.");
            assumeTrue(false, "QA_DB_URL not set; skipping PostgreSQL integration test.");
        }

        mapper = new ObjectMapper();
        catalog = new TrustedServiceCatalog();
        CitizenJwtService jwt = new CitizenJwtService(
                "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==",
                "samanvay-ai", 900L, 604800L, false, mapper);
        db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, mapper);
        db.init();

        storageRoot = Files.createTempDirectory("samanvay-p78-vault-");
        storage = new LocalPrivateDocumentStorageProvider(storageRoot);

        sfx = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        citId = "CIT-P78-" + sfx;
        admId = "ADM-P78-" + sfx;
        reqId = "SR-P78-" + sfx;
        opId = "OP-P78-" + sfx;
        appId = "APP-P78-" + sfx;

        try (Connection conn = db.openConnection()) {
            seedUser(conn, citId, citId.toLowerCase() + "@t.local", "CITIZEN");
            seedUser(conn, admId, admId.toLowerCase() + "@t.local", "ADMIN");
            exec(conn, "INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status) VALUES (?, ?, ?, 'T78', 'Vault P78', 'WEB', 'CREATED')",
                    reqId, "SRREF-" + sfx, citId);
            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'AADHAAR', 'ADDRESS_UPDATE', 'CREATED')",
                    opId, "OPREF-" + sfx, reqId);
            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status) VALUES (?, ?, ?, 'AADHAAR', 'DRAFT')",
                    appId, "APPREF-" + sfx, opId);
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        if (storageRoot != null && Files.exists(storageRoot)) {
            try (var walk = Files.walk(storageRoot)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                });
            }
        }
    }

    @Test
    void testF7606StreamingValidationChecksumAndCleanup() throws Exception {
        byte[] validPdf = createMinimalPdfBytes();
        String expectedSha = FileContentValidator.sha256Hex(validPdf);

        DocumentVaultService vault = new DocumentVaultService(
                db, catalog, mapper, storage, new MalwareScannerProvider.LocalDevEicarScanner(),
                5 * 1024 * 1024L, 12, 365, 4);

        AuthPrincipal cit = principal(citId, "CITIZEN");
        var doc = vault.uploadDocumentStream(appId, cit, "ADDRESS_PROOF", "proof.pdf", new ByteArrayInputStream(validPdf));
        assertEquals(expectedSha, doc.checksumSha256());
        assertEquals("application/pdf", doc.contentType());
        assertEquals("CLEAN", doc.scanStatus());

        // Oversized stream rejected BEFORE buffering full payload
        FileContentValidator tinyValidator = new FileContentValidator(128, 10, 1024);
        assertThrows(FileContentValidator.InvalidFileException.class,
                () -> tinyValidator.validateStreamToTempFile(new ByteArrayInputStream(new byte[256]), "big.pdf"));

        // ValidatedStream deletes its temp file on close()
        Path tempPath;
        try (FileContentValidator.ValidatedStream vs = new FileContentValidator(5 * 1024 * 1024L, 10, 1024)
                .validateStreamToTempFile(new ByteArrayInputStream(validPdf), "ok.pdf")) {
            tempPath = vs.tempFile();
            assertTrue(Files.exists(tempPath));
        }
        assertFalse(Files.exists(tempPath), "ValidatedStream.close() must delete temporary file");

        // Fail-closed streaming scanner rejects without leaving partial metadata
        DocumentVaultService failClosedVault = new DocumentVaultService(
                db, catalog, mapper, storage, new MalwareScannerProvider.FailClosedScanner("AV down"),
                5 * 1024 * 1024L, 12, 365, 4);
        assertThrows(DocumentVaultService.UnprocessableException.class,
                () -> failClosedVault.uploadDocumentStream(appId, cit, "ADDRESS_PROOF", "id.pdf", new ByteArrayInputStream(validPdf)));
        assertEquals(1, countDocsForApp(appId), "Failed scan must not persist metadata");
    }

    @Test
    void testF7606StreamingEicarSplitAcrossChunksAndClamAvInstream() throws Exception {
        // Place EICAR signature across an 8192-byte chunk boundary
        byte[] prefix = new byte[8185];
        Arrays.fill(prefix, (byte) 'A');
        byte[] sig = "EICAR-STANDARD-ANTIVIRUS-TEST-FILE".getBytes(StandardCharsets.ISO_8859_1);
        byte[] combined = new byte[prefix.length + sig.length];
        System.arraycopy(prefix, 0, combined, 0, prefix.length);
        System.arraycopy(sig, 0, combined, prefix.length, sig.length);

        var eicarScan = new MalwareScannerProvider.LocalDevEicarScanner()
                .scan(new ByteArrayInputStream(combined), combined.length);
        assertEquals(MalwareScannerProvider.ScanStatus.INFECTED, eicarScan.status());

        // Loopback ClamAV mock server verifying streaming zINSTREAM framing
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService ex = Executors.newSingleThreadExecutor();
            Future<String> serverResult = ex.submit(() -> {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    byte[] cmd = new byte[10];
                    in.readNBytes(cmd, 0, 10);
                    String header = new String(cmd, StandardCharsets.US_ASCII);
                    // Read chunk length + payload + zero terminator
                    int total = 0;
                    while (true) {
                        byte[] lenBytes = in.readNBytes(4);
                        int len = ByteBuffer.wrap(lenBytes).getInt();
                        if (len == 0) break;
                        in.readNBytes(len);
                        total += len;
                    }
                    s.getOutputStream().write("stream: OK\0\n".getBytes(StandardCharsets.US_ASCII));
                    s.getOutputStream().flush();
                    return header.trim() + ":" + total;
                }
            });

            byte[] payload = createMinimalPdfBytes();
            var clam = new MalwareScannerProvider.ClamAvScanner("127.0.0.1", port, 2000)
                    .scan(new ByteArrayInputStream(payload), payload.length);
            assertEquals(MalwareScannerProvider.ScanStatus.CLEAN, clam.status());
            assertEquals("zINSTREAM:" + payload.length, serverResult.get(3, TimeUnit.SECONDS));
            ex.shutdownNow();
        }
    }

    @Test
    void testF7606ConcurrentUploadLimitEnforced() throws Exception {
        byte[] validPdf = createMinimalPdfBytes();
        CountDownLatch scanEntered = new CountDownLatch(1);
        CountDownLatch releaseScan = new CountDownLatch(1);

        MalwareScannerProvider blockingScanner = new MalwareScannerProvider() {
            @Override public String scannerName() { return "BLOCKING_TEST"; }
            @Override public ScanResult scan(byte[] content) { return new ScanResult(ScanStatus.CLEAN, "ok"); }
            @Override public ScanResult scan(InputStream content, long contentLength) {
                scanEntered.countDown();
                try { releaseScan.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return new ScanResult(ScanStatus.CLEAN, "ok");
            }
        };

        DocumentVaultService vault = new DocumentVaultService(
                db, catalog, mapper, storage, blockingScanner,
                5 * 1024 * 1024L, 12, 365, 1);

        AuthPrincipal cit = principal(citId, "CITIZEN");
        ExecutorService ex = Executors.newSingleThreadExecutor();
        Future<?> first = ex.submit(() ->
                vault.uploadDocumentStream(appId, cit, "ADDRESS_PROOF", "first.pdf", new ByteArrayInputStream(validPdf)));
        assertTrue(scanEntered.await(5, TimeUnit.SECONDS));

        // Second concurrent upload must be rejected cleanly with UPLOAD_CONCURRENCY_LIMIT
        DocumentVaultService.ConflictException thrown = assertThrows(
                DocumentVaultService.ConflictException.class,
                () -> vault.uploadDocumentStream(appId, cit, "ADDRESS_PROOF", "second.pdf", new ByteArrayInputStream(validPdf)));
        assertEquals("UPLOAD_CONCURRENCY_LIMIT", thrown.code);

        releaseScan.countDown();
        assertNotNull(first.get(5, TimeUnit.SECONDS));
        ex.shutdownNow();
    }

    @Test
    void testF7607SchedulerDisabledGracePeriodAdvisoryLockAndIdempotency() throws Exception {
        String orphanOldKey = "vault/" + citId + "/" + UUID.randomUUID();
        String orphanFreshKey = "vault/" + citId + "/" + UUID.randomUUID();
        storage.store(orphanOldKey, new ByteArrayInputStream("old-orphan".getBytes(StandardCharsets.UTF_8)), 10, "application/pdf");
        storage.store(orphanFreshKey, new ByteArrayInputStream("fresh-orphan".getBytes(StandardCharsets.UTF_8)), 12, "application/pdf");

        Path oldPath = storageRoot.resolve(orphanOldKey);
        Files.setLastModifiedTime(oldPath, FileTime.from(Instant.now().minus(Duration.ofHours(3))));

        // 1. Disabled scheduler does NOT delete anything
        DocumentVaultService vault = new DocumentVaultService(
                db, catalog, mapper, storage, new MalwareScannerProvider.LocalDevEicarScanner(),
                5 * 1024 * 1024L, 12, 365);
        VaultReconciliationScheduler disabled = new VaultReconciliationScheduler(vault, false, 60);
        assertFalse(disabled.isEnabled());
        assertEquals(0, disabled.runScheduled().deletedOrphanObjects());
        assertTrue(storage.exists(orphanOldKey));

        // 2. Multi-instance safety: holding PostgreSQL advisory lock skips reconciliation safely
        VaultOrphanReconciler reconciler = new VaultOrphanReconciler(db, storage);
        try (Connection otherReplica = db.openConnection()) {
            try (PreparedStatement ps = otherReplica.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                ps.setLong(1, VaultOrphanReconciler.ADVISORY_LOCK_ID);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next() && rs.getBoolean(1));
                }
            }
            var skipped = reconciler.reconcile(Duration.ofMinutes(60));
            assertTrue(skipped.skippedBecauseLocked(), "Second replica must skip when advisory lock is held");
            assertTrue(storage.exists(orphanOldKey), "Locked-out replica must NOT delete orphan");
        }

        // 3. After lock release: old orphan deleted, fresh orphan preserved by grace period
        var report = reconciler.reconcile(Duration.ofMinutes(60));
        assertFalse(report.skippedBecauseLocked());
        assertEquals(1, report.deletedOrphanObjects());
        assertEquals(1, report.skippedWithinGracePeriod());
        assertFalse(storage.exists(orphanOldKey));
        assertTrue(storage.exists(orphanFreshKey));

        // 4. Repeated execution is idempotent
        var second = reconciler.reconcile(Duration.ofMinutes(60));
        assertEquals(0, second.deletedOrphanObjects());
    }

    private int countDocsForApp(String applicationId) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM application_documents WHERE application_id = ?")) {
            ps.setString(1, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private byte[] createMinimalPdfBytes() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }

    private AuthPrincipal principal(String id, String role) {
        return new AuthPrincipal(id, id.toLowerCase() + "@t.local", role, Set.of(role), "jti-" + id,
                "samanvay-ai", Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond());
    }

    private void seedUser(Connection conn, String id, String email, String role) throws SQLException {
        exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', 'ACTIVE', 'BCRYPT')",
                id, email, "Synthetic " + role);
        exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
    }

    private void exec(Connection conn, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
