package ai.samanvay.orchestrator.vault;

import java.io.IOException;
import java.io.InputStream;

/**
 * Pluggable private object-storage abstraction for Phase 7.2 — Secure Document Vault.
 * Implementations MUST never expose public URLs or accept unvalidated filesystem paths.
 */
public interface DocumentStorageProvider {

    String providerName();

    void store(String storageKey, InputStream data, long contentLength, String contentType) throws IOException;

    InputStream retrieve(String storageKey) throws IOException;

    boolean delete(String storageKey) throws IOException;

    boolean exists(String storageKey) throws IOException;
}
