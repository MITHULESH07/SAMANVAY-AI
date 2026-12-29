package ai.samanvay.orchestrator.vault;

import java.io.IOException;
import java.io.InputStream;

/**
 * Production S3-compatible private object storage contract.
 *
 * NOTE: Deployment/credential-dependent! Requires an S3 SDK dependency, private bucket
 * (Block Public Access enabled), SSE-KMS encryption key, and IAM least-privilege credentials
 * supplied via environment variables in production. Never fakes cloud storage when unconfigured.
 */
public class S3CompatibleDocumentStorageProvider implements DocumentStorageProvider {

    private final String bucket;
    private final String region;
    private final String kmsKeyId;

    public S3CompatibleDocumentStorageProvider(String bucket, String region, String kmsKeyId) {
        this.bucket = bucket != null ? bucket.trim() : "";
        this.region = region != null ? region.trim() : "";
        this.kmsKeyId = kmsKeyId != null ? kmsKeyId.trim() : "";
    }

    @Override
    public String providerName() {
        return "S3_COMPATIBLE_SSE_KMS";
    }

    private void failUnconfigured() {
        throw new IllegalStateException(
                "S3-compatible document storage is not configured in this runtime (bucket='" + bucket +
                "', region='" + region + "', kmsConfigured=" + !kmsKeyId.isBlank() + "). " +
                "Attach AWS SDK v2 S3Client and production IAM credentials before setting VAULT_STORAGE_PROVIDER=S3."
        );
    }

    @Override
    public void store(String storageKey, InputStream data, long contentLength, String contentType) throws IOException {
        failUnconfigured();
    }

    @Override
    public InputStream retrieve(String storageKey) throws IOException {
        failUnconfigured();
        return null;
    }

    @Override
    public boolean delete(String storageKey) throws IOException {
        failUnconfigured();
        return false;
    }

    @Override
    public boolean exists(String storageKey) throws IOException {
        failUnconfigured();
        return false;
    }
}
