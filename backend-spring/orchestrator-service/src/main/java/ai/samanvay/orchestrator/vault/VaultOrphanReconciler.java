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
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Safe, idempotent orphan reconciliation for LocalPrivateDocumentStorageProvider.
 *
 * Rules:
 * - Only inspects generated vault keys matching vault/<citizenId>/<uuid>.
 * - Never deletes files younger than the configured gracePeriod.
 * - Never deletes files that still have a matching document_metadata row.
 * - Never auto-deletes metadata rows for missing files (reports them for operator review).
 * - Audits deletions without exposing document contents.
 */
public class VaultOrphanReconciler {

    private static final Logger log = LoggerFactory.getLogger(VaultOrphanReconciler.class);
    private static final Pattern VAULT_KEY_PATTERN = Pattern.compile("^vault/[A-Za-z0-9._-]+/[0-9a-fA-F\\-]{36}$");

    public record ReconciliationReport(
            int scannedStorageObjects,
            int deletedOrphanObjects,
            int skippedWithinGracePeriod,
            List<String> missingObjectsForMetadata
    ) {}

    private final SamanvayDatabaseService db;
    private final LocalPrivateDocumentStorageProvider storage;

    public VaultOrphanReconciler(SamanvayDatabaseService db, LocalPrivateDocumentStorageProvider storage) {
        this.db = db;
        this.storage = storage;
    }

    public ReconciliationReport reconcile(Duration gracePeriod) {
        Instant cutoff = Instant.now().minus(gracePeriod != null ? gracePeriod : Duration.ofMinutes(60));
        Path root = storage.getRootDir();
        int scanned = 0;
        int deleted = 0;
        int skippedGrace = 0;
        List<String> missing = new ArrayList<>();

        Set<String> knownKeys = new HashSet<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT id, storage_key, upload_status FROM document_metadata WHERE storage_provider = 'LOCAL_PRIVATE'");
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
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load metadata keys during orphan reconciliation", e);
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
                    if (storage.delete(relKey)) {
                        deleted++;
                        log.info("Orphan reconciler deleted unreferenced vault object {}", relKey);
                        db.writeAuditLog("SYSTEM", "VAULT_ORPHAN_CLEANED", "DOCUMENT_STORAGE", relKey, "SUCCESS",
                                Map.of("graceCutoff", cutoff.toString()));
                    }
                }
            } catch (IOException e) {
                log.warn("Orphan reconciliation encountered I/O error: {}", e.getMessage());
            }
        }

        return new ReconciliationReport(scanned, deleted, skippedGrace, missing);
    }
}
