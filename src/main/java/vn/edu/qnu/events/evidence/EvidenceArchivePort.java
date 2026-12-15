package vn.edu.qnu.events.evidence;

import java.util.Optional;

/**
 * Kho lưu trữ (archive) cho ảnh minh chứng đã hết hạn online — QE-47 / QE-203.
 * Tách khỏi {@link EvidenceStoragePort} (kho online, A0) để retention chỉ xóa bản online
 * sau khi đã đọc lại xác minh bản trong kho này.
 */
public interface EvidenceArchivePort {

    void put(String storageKey, byte[] content);

    Optional<byte[]> get(String storageKey);

    boolean exists(String storageKey);
}
