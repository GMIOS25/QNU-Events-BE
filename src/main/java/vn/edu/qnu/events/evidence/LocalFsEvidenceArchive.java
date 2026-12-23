package vn.edu.qnu.events.evidence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Adapter kho lưu trữ trên filesystem cục bộ. Dùng lại {@link LocalPrivateFsEvidenceStorage} (kiểm khóa,
 * chống path traversal/symlink, ghi nguyên tử) với thư mục gốc riêng, không cho trùng thư mục online.
 */
@Component
public class LocalFsEvidenceArchive implements EvidenceArchivePort {

    private final LocalPrivateFsEvidenceStorage delegate;
    private final Path rootPath;

    public LocalFsEvidenceArchive(
            @Value("${app.retention.archive-dir:./data/evidence-archive}") String archiveDir,
            @Value("${app.storage.evidence-dir:./data/evidence}") String onlineDir
    ) {
        if (archiveDir == null || archiveDir.isBlank()) {
            throw new EvidenceStorageException("Evidence archive directory must not be blank");
        }
        this.rootPath = Path.of(archiveDir).toAbsolutePath().normalize();
        Path onlinePath = Path.of(onlineDir).toAbsolutePath().normalize();
        if (rootPath.startsWith(onlinePath) || onlinePath.startsWith(rootPath)) {
            throw new EvidenceStorageException("Evidence archive directory must be separate from the online evidence directory");
        }
        this.delegate = new LocalPrivateFsEvidenceStorage(rootPath.toString());
    }

    @Override
    public void put(String storageKey, byte[] content) {
        delegate.put(storageKey, content);
    }

    @Override
    public Optional<byte[]> get(String storageKey) {
        return delegate.get(storageKey);
    }

    @Override
    public boolean exists(String storageKey) {
        return delegate.exists(storageKey);
    }
}
