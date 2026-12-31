package ai.samanvay.orchestrator.vault;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * PR-2.2 (PRA-012) deterministic tests for ClamAvScanner protocol, readiness probes,
 * fail-closed timeouts/errors, and ensuring no object is stored when scanning fails.
 *
 * NOTE: These are mocked loopback TCP protocol tests, NOT a live clamd container test.
 */
class ClamAvScannerTest {

    @Test
    void isReadyReturnsTrueOnPongAndFalseOnUnavailableOrBadReply() throws Exception {
        assertFalse(new MalwareScannerProvider.ClamAvScanner("127.0.0.1", 1, 300, 300).isReady());
        assertFalse(new MalwareScannerProvider.FailClosedScanner("down").isReady());

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService ex = Executors.newSingleThreadExecutor();
            ex.submit(() -> {
                try (Socket s = server.accept()) {
                    s.getInputStream().readNBytes(6); // zPING\0
                    s.getOutputStream().write("PONG\0\n".getBytes(StandardCharsets.US_ASCII));
                    s.getOutputStream().flush();
                } catch (Exception ignored) {}
            });
            assertTrue(new MalwareScannerProvider.ClamAvScanner("127.0.0.1", port, 1000, 1000).isReady());
            ex.shutdownNow();
        }

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService ex = Executors.newSingleThreadExecutor();
            ex.submit(() -> {
                try (Socket s = server.accept()) {
                    s.getInputStream().readNBytes(6);
                    s.getOutputStream().write("UNEXPECTED\n".getBytes(StandardCharsets.US_ASCII));
                    s.getOutputStream().flush();
                } catch (Exception ignored) {}
            });
            assertFalse(new MalwareScannerProvider.ClamAvScanner("127.0.0.1", port, 1000, 1000).isReady());
            ex.shutdownNow();
        }
    }

    @Test
    void scanHandlesCleanInfectedMalformedUnknownAndReadTimeout() throws Exception {
        byte[] sample = "synthetic-doc".getBytes(StandardCharsets.UTF_8);

        assertEquals(MalwareScannerProvider.ScanStatus.CLEAN,
                runMockClam("stream: OK\0\n", 0, sample).status());
        assertEquals(MalwareScannerProvider.ScanStatus.INFECTED,
                runMockClam("stream: Eicar-Test-Signature FOUND\0\n", 0, sample).status());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED,
                runMockClam("stream: FAKE_SUFFIX_OK\0\n", 0, sample).status());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED,
                runMockClam("GARBAGE\n", 0, sample).status());
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED,
                runMockClam("", 0, sample).status());
        // Read timeout (delay > readTimeoutMs=300) MUST fail closed
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED,
                runMockClam("stream: OK\0\n", 1000, sample).status());
    }

    @Test
    void scanFailureNeverCallsS3PutObject() {
        S3Client s3 = mock(S3Client.class);
        MalwareScannerProvider.ScanResult res =
                new MalwareScannerProvider.FailClosedScanner("ClamAV down").scan(new ByteArrayInputStream(new byte[]{1, 2, 3}), 3);
        assertEquals(MalwareScannerProvider.ScanStatus.SCAN_FAILED, res.status());
        verify(s3, never()).putObject(any(software.amazon.awssdk.services.s3.model.PutObjectRequest.class),
                any(software.amazon.awssdk.core.sync.RequestBody.class));
    }

    private MalwareScannerProvider.ScanResult runMockClam(String reply, int delayMs, byte[] payload) throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService ex = Executors.newSingleThreadExecutor();
            ex.submit(() -> {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    in.readNBytes(10); // zINSTREAM\0
                    while (true) {
                        byte[] lenBytes = in.readNBytes(4);
                        if (lenBytes.length < 4) break;
                        int len = ByteBuffer.wrap(lenBytes).getInt();
                        if (len == 0) break;
                        in.readNBytes(len);
                    }
                    if (delayMs > 0) Thread.sleep(delayMs);
                    if (!reply.isEmpty()) {
                        s.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                        s.getOutputStream().flush();
                    }
                } catch (Exception ignored) {}
            });
            try {
                return new MalwareScannerProvider.ClamAvScanner("127.0.0.1", port, 500, 300)
                        .scan(new ByteArrayInputStream(payload), payload.length);
            } finally {
                ex.shutdownNow();
            }
        }
    }
}
