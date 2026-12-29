package ai.samanvay.orchestrator.vault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.UUID;

/**
 * Private local filesystem storage provider for development and isolated QA/CI.
 * Writes strictly under a configurable root outside any public/static web directory,
 * validates every key against path traversal, and uses atomic temp-file replacement.
 */
public class LocalPrivateDocumentStorageProvider implements DocumentStorageProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalPrivateDocumentStorageProvider.class);
    private final Path rootDir;

    public LocalPrivateDocumentStorageProvider(Path rootDir) {
        this.rootDir = rootDir.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootDir);
            restrictDirectoryPermissions(this.rootDir);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to initialize private vault storage directory: " + this.rootDir, e);
        }
    }

    public Path getRootDir() {
        return rootDir;
    }

    @Override
    public String providerName() {
        return "LOCAL_PRIVATE";
    }

    @Override
    public void store(String storageKey, InputStream data, long contentLength, String contentType) throws IOException {
        Path target = resolveSafe(storageKey);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp-" + UUID.randomUUID());
        try {
            long written = Files.copy(data, tmp, StandardCopyOption.REPLACE_EXISTING);
            if (contentLength >= 0 && written != contentLength) {
                throw new IOException("Incomplete write: expected " + contentLength + " bytes, wrote " + written);
            }
            restrictFilePermissions(tmp);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            restrictFilePermissions(target);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override
    public InputStream retrieve(String storageKey) throws IOException {
        Path target = resolveSafe(storageKey);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw new NoSuchFileException("Document object not found.");
        }
        return Files.newInputStream(target, StandardOpenOption.READ);
    }

    @Override
    public boolean delete(String storageKey) throws IOException {
        Path target = resolveSafe(storageKey);
        return Files.deleteIfExists(target);
    }

    @Override
    public boolean exists(String storageKey) throws IOException {
        Path target = resolveSafe(storageKey);
        return Files.exists(target) && Files.isRegularFile(target);
    }

    Path resolveSafe(String storageKey) throws IOException {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IOException("Storage key must not be empty.");
        }
        if (storageKey.contains("\0") || storageKey.contains("\\") || storageKey.startsWith("/") || storageKey.contains(":")) {
            throw new SecurityException("Invalid storage key rejected.");
        }
        Path resolved = rootDir.resolve(storageKey).normalize().toAbsolutePath();
        if (!resolved.startsWith(rootDir) || resolved.equals(rootDir)) {
            throw new SecurityException("Path traversal attempt rejected.");
        }
        return resolved;
    }

    private void restrictDirectoryPermissions(Path dir) {
        try {
            Files.setPosixFilePermissions(dir, Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE
            ));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows / non-POSIX filesystem
            log.debug("POSIX permissions not supported on {}", dir);
        }
    }

    private void restrictFilePermissions(Path file) {
        try {
            Files.setPosixFilePermissions(file, Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
            ));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows / non-POSIX filesystem
        }
    }
}
