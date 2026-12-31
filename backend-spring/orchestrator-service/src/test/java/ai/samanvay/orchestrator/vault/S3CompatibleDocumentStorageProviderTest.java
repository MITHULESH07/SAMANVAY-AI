package ai.samanvay.orchestrator.vault;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * PR-2.1 (PRA-002) deterministic unit tests for S3CompatibleDocumentStorageProvider
 * verifying SSE-KMS enforcement, streaming I/O, error translation, key validation,
 * and fail-fast startup guards (no external AWS account required).
 */
class S3CompatibleDocumentStorageProviderTest {

    private static final String BUCKET = "samanvay-private-vault-test";
    private static final String REGION = "ap-south-1";
    private static final String KMS_KEY = "arn:aws:kms:ap-south-1:123456789012:key/test-key-id";
    private static final String KEY = "vault/CIT-100/11111111-2222-3333-4444-555555555555";

    @Test
    void storeEnforcesAwsKmsEncryptionAndExactMetadata() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().eTag("etag-1").build());

        S3CompatibleDocumentStorageProvider provider =
                new S3CompatibleDocumentStorageProvider(s3, BUCKET, REGION, KMS_KEY);
        byte[] payload = "synthetic-pdf-bytes".getBytes(StandardCharsets.UTF_8);

        provider.store(KEY, new ByteArrayInputStream(payload), payload.length, "application/pdf");

        ArgumentCaptor<PutObjectRequest> reqCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(reqCaptor.capture(), any(RequestBody.class));
        PutObjectRequest captured = reqCaptor.getValue();

        assertEquals(BUCKET, captured.bucket());
        assertEquals(KEY, captured.key());
        assertEquals("application/pdf", captured.contentType());
        assertEquals(payload.length, captured.contentLength());
        assertEquals(ServerSideEncryption.AWS_KMS, captured.serverSideEncryption());
        assertEquals(KMS_KEY, captured.ssekmsKeyId());
    }

    @Test
    void retrieveExistsAndDeleteHandleNormalAndMissingObjects() throws Exception {
        S3Client s3 = mock(S3Client.class);
        byte[] payload = "vault-content".getBytes(StandardCharsets.UTF_8);
        ResponseInputStream<GetObjectResponse> responseStream = new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength((long) payload.length).build(),
                AbortableInputStream.create(new ByteArrayInputStream(payload)));

        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(responseStream);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().build());

        S3CompatibleDocumentStorageProvider provider =
                new S3CompatibleDocumentStorageProvider(s3, BUCKET, REGION, KMS_KEY);

        assertTrue(provider.exists(KEY));
        try (var in = provider.retrieve(KEY)) {
            assertArrayEquals(payload, in.readAllBytes());
        }
        assertTrue(provider.delete(KEY));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));

        // Missing object behavior
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());
        when(s3.getObject(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());

        assertFalse(provider.exists(KEY));
        assertFalse(provider.delete(KEY));
        assertThrows(NoSuchFileException.class, () -> provider.retrieve(KEY));
    }

    @Test
    void accessDeniedThrowsIoExceptionInsteadOfReturningFalse() {
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(403).message("Access Denied").build());

        S3CompatibleDocumentStorageProvider provider =
                new S3CompatibleDocumentStorageProvider(s3, BUCKET, REGION, KMS_KEY);
        assertThrows(IOException.class, () -> provider.exists(KEY));
    }

    @Test
    void rejectsMissingConfigurationInsecureProdEndpointAndTraversalKeys() {
        assertThrows(IllegalStateException.class,
                () -> new S3CompatibleDocumentStorageProvider("", REGION, KMS_KEY, null, false, 5000, true));
        assertThrows(IllegalStateException.class,
                () -> new S3CompatibleDocumentStorageProvider(BUCKET, "", KMS_KEY, null, false, 5000, true));
        assertThrows(IllegalStateException.class,
                () -> new S3CompatibleDocumentStorageProvider(BUCKET, REGION, "", null, false, 5000, true));
        assertThrows(IllegalStateException.class,
                () -> new S3CompatibleDocumentStorageProvider(BUCKET, REGION, KMS_KEY, "http://minio.local:9000", true, 5000, true));
        assertThrows(IllegalStateException.class,
                () -> new S3CompatibleDocumentStorageProvider(BUCKET, REGION, KMS_KEY, "https://user:pass@minio.local", true, 5000, true));

        S3Client s3 = mock(S3Client.class);
        S3CompatibleDocumentStorageProvider provider =
                new S3CompatibleDocumentStorageProvider(s3, BUCKET, REGION, KMS_KEY);
        assertThrows(SecurityException.class, () -> provider.exists("../secret"));
        assertThrows(SecurityException.class, () -> provider.exists("/leading-slash"));
        assertThrows(SecurityException.class, () -> provider.exists("vault\\backslash"));
    }
}
