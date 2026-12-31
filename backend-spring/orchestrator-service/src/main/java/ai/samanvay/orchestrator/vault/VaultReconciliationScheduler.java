package ai.samanvay.orchestrator.vault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Phase 7.8 (F-76-07): Configurable scheduled trigger for VaultOrphanReconciler.
 * Conservative defaults: enabled=true, interval=3600000ms (1h), grace=60min.
 * Multi-instance safety is enforced inside VaultOrphanReconciler via PostgreSQL advisory locking.
 */
@Component
public class VaultReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(VaultReconciliationScheduler.class);

    private final DocumentVaultService vaultService;
    private final boolean enabled;
    private final long graceMinutes;

    public VaultReconciliationScheduler(
            DocumentVaultService vaultService,
            @Value("${samanvay.vault.reconcile.enabled:true}") boolean enabled,
            @Value("${samanvay.vault.reconcile.grace-minutes:60}") long graceMinutes) {
        this.vaultService = vaultService;
        this.enabled = enabled;
        this.graceMinutes = Math.max(5L, graceMinutes);
    }

    public boolean isEnabled() {
        return enabled;
    }

    @Scheduled(
            fixedDelayString = "${samanvay.vault.reconcile.interval-ms:3600000}",
            initialDelayString = "${samanvay.vault.reconcile.initial-delay-ms:300000}"
    )
    public VaultOrphanReconciler.ReconciliationReport runScheduled() {
        if (!enabled) {
            return new VaultOrphanReconciler.ReconciliationReport(0, 0, 0, java.util.List.of(), false);
        }
        if (!(vaultService.getStorage() instanceof LocalPrivateDocumentStorageProvider local)) {
            log.debug("Vault reconciliation scheduler skipped: storage provider {} is not LOCAL_PRIVATE.",
                    vaultService.getStorage().providerName());
            return new VaultOrphanReconciler.ReconciliationReport(0, 0, 0, java.util.List.of(), false);
        }
        try {
            VaultOrphanReconciler reconciler = new VaultOrphanReconciler(vaultService.getDb(), local);
            return reconciler.reconcile(Duration.ofMinutes(graceMinutes));
        } catch (Exception e) {
            log.warn("Scheduled vault orphan reconciliation failed safely: {}", e.getMessage());
            return new VaultOrphanReconciler.ReconciliationReport(0, 0, 0, java.util.List.of(), false);
        }
    }
}
