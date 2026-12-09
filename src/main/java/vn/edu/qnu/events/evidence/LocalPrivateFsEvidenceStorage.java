package vn.edu.qnu.events.evidence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Local private-directory implementation of {@link EvidenceStoragePort} enforcing strict key sanitization
 * and path-traversal / symlink-escape protection.
 */
@Component
public class LocalPrivateFsEvidenceStorage implements EvidenceStoragePort {

    private static final Pattern SAFE_STORAGE_KEY = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private final Path rootPath;

    public LocalPrivateFsEvidenceStorage(
            @Value("${app.storage.evidence-dir:./data/evidence}") String rootDir
    ) {
        if (rootDir == null || rootDir.isBlank()) {
            throw new EvidenceStorageException("Evidence storage directory must not be blank");
        }
        this.rootPath = Path.of(rootDir).toAbsolutePath().normalize();
    }

    @Override
    public void put(String storageKey, byte[] content) {
        if (content == null) {
            throw new EvidenceStorageException("Evidence content must not be null");
        }
        Path target = resolveSafePath(storageKey);
        Path tempFile = null;
        try {
            Files.createDirectories(rootPath);
            verifyRealRootContainment(target, false);
            tempFile = Files.createTempFile(rootPath, ".tmp-", ".part");
            Files.write(tempFile, content);
            try {
                Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (EvidenceStorageException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new EvidenceStorageException("Failed to write evidence key: " + storageKey, ex);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // Best effort cleanup for orphaned staging file
                }
            }
        }
    }

    @Override
    public Optional<byte[]> get(String storageKey) {
        Path target = resolveSafePath(storageKey);
        if (!Files.exists(target)) {
            return Optional.empty();
        }
        try {
            verifyRealRootContainment(target, true);
            return Optional.of(Files.readAllBytes(target));
        } catch (EvidenceStorageException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new EvidenceStorageException("Failed to read evidence key: " + storageKey, ex);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        Path target = resolveSafePath(storageKey);
        if (!Files.exists(target)) {
            return false;
        }
        try {
            verifyRealRootContainment(target, true);
            return Files.isRegularFile(target);
        } catch (EvidenceStorageException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new EvidenceStorageException("Failed to inspect evidence key: " + storageKey, ex);
        }
    }

    @Override
    public boolean delete(String storageKey) {
        Path target = resolveSafePath(storageKey);
        if (!Files.exists(target)) {
            return false;
        }
        try {
            verifyRealRootContainment(target, true);
            return Files.deleteIfExists(target);
        } catch (EvidenceStorageException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new EvidenceStorageException("Failed to delete evidence key: " + storageKey, ex);
        }
    }

    private Path resolveSafePath(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new EvidenceStorageException("Evidence storage key must not be blank");
        }
        if (!SAFE_STORAGE_KEY.matcher(storageKey).matches()
                || ".".equals(storageKey)
                || "..".equals(storageKey)
                || storageKey.contains("..")) {
            throw new EvidenceStorageException("Unsafe evidence storage key: " + storageKey);
        }
        Path candidate = rootPath.resolve(storageKey).normalize();
        if (!candidate.startsWith(rootPath) || !rootPath.equals(candidate.getParent())) {
            throw new EvidenceStorageException("Evidence key resolves outside root directory: " + storageKey);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw new EvidenceStorageException("Symbolic link is not permitted for evidence key: " + storageKey);
        }
        return candidate;
    }

    private void verifyRealRootContainment(Path target, boolean requireExistingTarget) throws IOException {
        if (Files.isSymbolicLink(target)) {
            throw new EvidenceStorageException("Symbolic link is not permitted in evidence storage");
        }
        Path realRoot = Files.exists(rootPath) ? rootPath.toRealPath() : rootPath;
        if (Files.exists(target)) {
            Path realTarget = target.toRealPath();
            if (!realTarget.startsWith(realRoot)) {
                throw new EvidenceStorageException("Resolved evidence path escapes root directory");
            }
        } else if (requireExistingTarget) {
            throw new EvidenceStorageException("Evidence target missing unexpectedly");
        }
    }
}
