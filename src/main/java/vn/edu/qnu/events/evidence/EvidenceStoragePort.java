package vn.edu.qnu.events.evidence;

import java.util.Optional;

/**
 * Storage port isolating private attendance evidence binary persistence from S3/local FS specifics.
 */
public interface EvidenceStoragePort {

    void put(String storageKey, byte[] content);

    Optional<byte[]> get(String storageKey);

    boolean exists(String storageKey);

    boolean delete(String storageKey);
}
