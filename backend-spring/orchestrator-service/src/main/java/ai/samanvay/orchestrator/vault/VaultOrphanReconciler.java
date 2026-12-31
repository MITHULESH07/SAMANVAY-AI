package ai.samanvay.orchestrator.vault;

import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Safe, idempotent, multi-instance coordinated orphan reconciliation for
 * LocalPrivateDocumentStorageProvider (Phase 7.8 / F-76-07).
 *
 * Rules:
 * - Only inspects generated vault keys matching vault/<citizenId>/<uuid>.
 * - Never runs overlapping cycles locally (AtomicBoolean) or across replicas
 *   (PostgreSQL session-level non-blocking advisory lock 76070001L).
 * - Never deletes files younger than the configured gracePeriod.
 * - Never deletes files referenced by document_metadata or any active/shared
 *   application_documents association (re-checked immediately before delete).
 * - Never auto-deletes metadata rows for missing files or on storage errors.
 * - Audits deletions and logs summaries without exposing document contents.
 */
public class VaultOrphanReconciler {

    private static final Logger log = LoggerFactory.getLogger(VaultOrphanReconciler.class);
    private static final Pattern VAULT_KEY_PATTERN = Pattern.compile("^vault/[A-Za-z0-9._-]+/[0-9a-fA-F\\-]{36}$");
    public static final long ADVISORY_LOCK_ID = 76070001L;

    public record ReconciliationReport(
            int scannedStorageObjects,
            int deletedOrphanObjects,
            int skippedWithinGracePeriod,
            List<String> missingObjectsForMetadata,
            boolean skippedBecauseLocked
    ) {
        public ReconciliationReport(int scanned, int deleted, int skippedGrace, List<String> missing) {
            this(scanned, deleted, skippedGrace, missing, false);
        }
    }

    private final SamanvayDatabaseService db;
    private final LocalPrivateDocumentStorageProvider storage;
    private final AtomicBoolean localRunning = new AtomicBoolean(false);

    public VaultOrphanReconciler(SamanvayDatabaseService db, LocalPrivateDocumentStorageProvider storage) {
        this.db = db;
        this.storage = storage;
    }

    public ReconciliationReport reconcile(Duration gracePeriod) {
        if (!localRunning.compareAndSet(false, true)) {
            log.debug("Orphan reconciler skipped: local run already in progress.");
            return new ReconciliationReport(0, 0, 0, List.of(), true);
        }

        Connection lockConn = null;
        boolean advisoryAcquired = false;
        try {
            lockConn = db.openConnection();
            try (PreparedStatement ps = lockConn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                ps.setLong(1, ADVISORY_LOCK_ID);
                try (ResultSet rs = ps.executeQuery()) {
                    advisoryAcquired = rs.next() && rs.getBoolean(1);
                }
            }
            if (!advisoryAcquired) {
                log.debug("Orphan reconciler skipped: another replica holds advisory lock {}.", ADVISORY_LOCK_ID);
                return new ReconciliationReport(0, 0, 0, List.of(), true);
            }

            Instant cutoff = Instant.now().minus(gracePeriod != null ? gracePeriod : Duration.ofMinutes(60));
            Path root = storage.getRootDir();
            int scanned = 0;
            int deleted = 0;
            int skippedGrace = 0;
            List<String> missing = new ArrayList<>();

            Set<String> knownKeys = new HashSet<>();
            try (PreparedStatement ps = lockConn.prepareStatement(
                    "SELECT id, storage_key, upload_status FROM document_metadata WHERE storage_provider = 'LOCAL_PRIVATE'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString("storage_key");
                    String status = rs.getString("upload_status");
                    if (key != null && !key.isBlank()) {
                        knownKeys.add(key);
                        if (!"DELETED".equals(status)) {
                            try {
                                if (!storage.exists(key)) {
                                    missing.add(rs.getString("id"));
                                }
                            } catch (IOException | SecurityException ignored) {
                                missing.add(rs.getString("id"));
                            }
                        }
                    }
                }
            }

            Path vaultDir = root.resolve("vault");
            if (Files.isDirectory(vaultDir)) {
                try (Stream<Path> walk = Files.walk(vaultDir)) {
                    List<Path> files = walk.filter(Files::isRegularFile).toList();
                    for (Path f : files) {
                        String relKey = root.relativize(f).toString().replace('\\', '/');
                        if (!VAULT_KEY_PATTERN.matcher(relKey).matches()) {
                            continue; // Never touch non-generated vault files
                        }
                        scanned++;
                        if (knownKeys.contains(relKey)) {
                            continue;
                        }
                        BasicFileAttributes attrs = Files.readAttributes(f, BasicFileAttributes.class);
                        if (attrs.lastModifiedTime().toInstant().isAfter(cutoff)) {
                            skippedGrace++;
                            continue;
                        }
                        // Re-check DB immediately before deleting to guard against concurrent uploads / shared docs
                        if (isKeyReferencedInDb(lockConn, relKey)) {
                            continue;
                        }
                        try {
                            if (storage.delete(relKey)) {
                                deleted++;
                                log.info("Orphan reconciler deleted unreferenced vault object {}", relKey);
                                db.writeAuditLog("SYSTEM", "VAULT_ORPHAN_CLEANED", "DOCUMENT_STORAGE", relKey, "SUCCESS",
                                        Map.of("graceCutoff", cutoff.toString()));
                            }
                        } catch (IOException | SecurityException delErr) {
                            log.warn("Orphan reconciler failed to delete {}: {} (metadata untouched)", relKey, delErr.getClass().getSimpleName());
                        }
                    }
                } catch (IOException e) {
                    log.warn("Orphan reconciliation encountered I/O error: {}", e.getMessage());
                }
            }

            log.info("Orphan reconciliation complete: scanned={} deleted={} skippedGrace={} missingMetadata={}",
                    scanned, deleted, skippedGrace, missing.size());
            return new ReconciliationReport(scanned, deleted, skippedGrace, missing, false);
        } catch (Exception e) {
            throw new IllegalStateException("Failed during orphan reconciliation", e);
        } finally {
            if (lockConn != null) {
                if (advisoryAcquired) {
                    try (PreparedStatement ps = lockConn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                        ps.setLong(1, ADVISORY_LOCK_ID);
                        ps.executeQuery().close();
                    } catch (Exception ignored) {}
                }
                try { lockConn.close(); } catch (Exception ignored) {}
            }
            localRunning.set(false);
        }
    }

    private boolean isKeyReferencedInDb(Connection conn, String storageKey) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT 1
                FROM document_metadata d
                LEFT JOIN application_documents ad ON ad.document_id = d.id AND ad.association_status = 'ACTIVE'
                WHERE d.storage_key = ? AND (d.upload_status <> 'DELETED' OR ad.id IS NOT NULL)
                LIMIT 1
                """)) {
            ps.setString(1, storageKey);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
}
