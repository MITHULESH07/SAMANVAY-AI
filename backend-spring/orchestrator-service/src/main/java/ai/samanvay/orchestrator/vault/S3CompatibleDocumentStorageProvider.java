package ai.samanvay.orchestrator.vault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;

/**
 * Production S3-compatible private object storage implementation (PR-2.1 / PRA-002).
 *
 * Security & operational guarantees:
 * - Uses AWS SDK for Java v2 {@link S3Client} with {@link DefaultCredentialsProvider}
 *   (supports IAM roles, EKS IRSA, ECS task roles, and standard env credentials — never hardcoded).
 * - Mandates explicit bucket, region, and KMS key ID on startup (no silent fallback to SSE-S3,
 *   unencrypted uploads, or local disk).
 * - Applies {@link ServerSideEncryption#AWS_KMS} and explicit ssekmsKeyId to every PutObject upload.
 * - Never generates public URLs or auto-creates buckets.
 * - Enforces bounded request timeouts and conservative retry behavior.
 * - Validates every object key against path traversal and unsafe characters.
 */
public class S3CompatibleDocumentStorageProvider implements DocumentStorageProvider, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(S3CompatibleDocumentStorageProvider.class);

    private final S3Client s3Client;
    private final String bucket;
    private final String region;
    private final String kmsKeyId;
    private final boolean ownsClient;

    /**
     * Full production constructor using AWS SDK v2 DefaultCredentialsProvider.
     */
    public S3CompatibleDocumentStorageProvider(
            String bucket,
            String region,
            String kmsKeyId,
            String endpointOverride,
            boolean pathStyleAccess,
            long timeoutMs,
            boolean isProduction) {
        this.bucket = requireNonBlank(bucket, "VAULT_S3_BUCKET");
        this.region = requireNonBlank(region, "VAULT_S3_REGION");
        this.kmsKeyId = requireNonBlank(kmsKeyId, "VAULT_S3_KMS_KEY_ID");

        Duration boundedTimeout = Duration.ofMillis(Math.max(1000L, Math.min(timeoutMs, 120_000L)));
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(this.region))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(boundedTimeout)
                        .apiCallAttemptTimeout(boundedTimeout)
                        .retryStrategy(r -> r.maxAttempts(3))
                        .build())
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(pathStyleAccess)
                        .build());

        if (endpointOverride != null && !endpointOverride.isBlank()) {
            URI endpointUri = parseAndValidateEndpoint(endpointOverride.trim(), isProduction);
            builder.endpointOverride(endpointUri);
        }

        this.s3Client = builder.build();
        this.ownsClient = true;
        log.info("Initialized S3-compatible document vault provider (region={}, pathStyle={}, kmsConfigured=true, customEndpoint={})",
                this.region, pathStyleAccess, endpointOverride != null && !endpointOverride.isBlank());
    }

    /** Backwards-compatible 3-arg constructor enforcing mandatory bucket, region, and KMS key. */
    public S3CompatibleDocumentStorageProvider(String bucket, String region, String kmsKeyId) {
        this(bucket, region, kmsKeyId, null, false, 15_000L, true);
    }

    /** Injection constructor for deterministic unit/mocked AWS SDK tests. */
    public S3CompatibleDocumentStorageProvider(S3Client s3Client, String bucket, String region, String kmsKeyId) {
        if (s3Client == null) {
            throw new IllegalArgumentException("S3Client must not be null.");
        }
        this.s3Client = s3Client;
        this.bucket = requireNonBlank(bucket, "VAULT_S3_BUCKET");
        this.region = requireNonBlank(region, "VAULT_S3_REGION");
        this.kmsKeyId = requireNonBlank(kmsKeyId, "VAULT_S3_KMS_KEY_ID");
        this.ownsClient = false;
    }

    @Override
    public String providerName() {
        return "S3_COMPATIBLE_SSE_KMS";
    }

    @Override
    public void store(String storageKey, InputStream data, long contentLength, String contentType) throws IOException {
        validateKey(storageKey);
        if (data == null || contentLength < 0) {
            throw new IOException("Invalid upload stream or content length.");
        }
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .contentType(contentType != null && !contentType.isBlank() ? contentType : "application/octet-stream")
                    .contentLength(contentLength)
                    .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                    .ssekmsKeyId(kmsKeyId)
                    .build();
            s3Client.putObject(request, RequestBody.fromInputStream(data, contentLength));
        } catch (S3Exception e) {
            throw new IOException("S3 storage upload failed (status=" + e.statusCode() + ", code=" + safeErrorCode(e) + ").", e);
        } catch (SdkException e) {
            throw new IOException("S3 storage upload failed (" + e.getClass().getSimpleName() + ").", e);
        }
    }

    @Override
    public InputStream retrieve(String storageKey) throws IOException {
        validateKey(storageKey);
        try {
            GetObjectRequest request = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            return s3Client.getObject(request);
        } catch (NoSuchKeyException e) {
            throw new NoSuchFileException("Document object not found.");
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new NoSuchFileException("Document object not found.");
            }
            throw new IOException("S3 storage retrieval failed (status=" + e.statusCode() + ", code=" + safeErrorCode(e) + ").", e);
        } catch (SdkException e) {
            throw new IOException("S3 storage retrieval failed (" + e.getClass().getSimpleName() + ").", e);
        }
    }

    @Override
    public boolean delete(String storageKey) throws IOException {
        validateKey(storageKey);
        try {
            if (!exists(storageKey)) {
                return false;
            }
            DeleteObjectRequest request = DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            s3Client.deleteObject(request);
            return true;
        } catch (S3Exception e) {
            throw new IOException("S3 storage delete failed (status=" + e.statusCode() + ", code=" + safeErrorCode(e) + ").", e);
        } catch (SdkException e) {
            throw new IOException("S3 storage delete failed (" + e.getClass().getSimpleName() + ").", e);
        }
    }

    @Override
    public boolean exists(String storageKey) throws IOException {
        validateKey(storageKey);
        try {
            HeadObjectRequest request = HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            s3Client.headObject(request);
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw new IOException("S3 storage existence check failed (status=" + e.statusCode() + ", code=" + safeErrorCode(e) + ").", e);
        } catch (SdkException e) {
            throw new IOException("S3 storage existence check failed (" + e.getClass().getSimpleName() + ").", e);
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            try {
                s3Client.close();
            } catch (Exception ignored) {
                log.debug("Ignored error closing S3Client on shutdown.");
            }
        }
    }

    static void validateKey(String storageKey) throws IOException {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IOException("Storage key must not be empty.");
        }
        if (storageKey.contains("\0") || storageKey.contains("\\") || storageKey.startsWith("/")
                || storageKey.contains(":") || storageKey.contains("..")) {
            throw new SecurityException("Invalid S3 storage key rejected.");
        }
    }

    private static String requireNonBlank(String value, String envVar) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "SECURITY [S3_COMPATIBLE]: " + envVar + " must be explicitly configured when VAULT_STORAGE_PROVIDER=S3/S3_COMPATIBLE.");
        }
        return value.trim();
    }

    private static URI parseAndValidateEndpoint(String raw, boolean isProduction) {
        try {
            URI uri = new URI(raw);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new IllegalStateException("VAULT_S3_ENDPOINT must be a valid absolute URL.");
            }
            if (isProduction && !"https".equalsIgnoreCase(scheme)) {
                throw new IllegalStateException("SECURITY [S3_COMPATIBLE]: VAULT_S3_ENDPOINT must use HTTPS in production profiles.");
            }
            if (uri.getRawUserInfo() != null) {
                throw new IllegalStateException("SECURITY [S3_COMPATIBLE]: VAULT_S3_ENDPOINT must not embed credentials.");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IllegalStateException("VAULT_S3_ENDPOINT is malformed.");
        }
    }

    private static String safeErrorCode(S3Exception e) {
        return (e.awsErrorDetails() != null && e.awsErrorDetails().errorCode() != null)
                ? e.awsErrorDetails().errorCode()
                : "S3_ERROR";
    }
}
