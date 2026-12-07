package vn.edu.qnu.events.importer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

/**
 * Generates deterministic RFC 4122 §4.3 SHA-1 UUID v5 identifiers for academic catalog records
 * when optional UUID columns are blank.
 */
public final class DeterministicUuidV5 {

    /** Standard RFC 4122 DNS namespace UUID. */
    public static final UUID DNS_NAMESPACE = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

    private DeterministicUuidV5() {
    }

    /**
     * Generates a deterministic UUID v5 using {@link #DNS_NAMESPACE} and the given canonical name
     * (e.g., {@code "qnu:department:105"}).
     */
    public static UUID fromName(String name) {
        return generate(DNS_NAMESPACE, name);
    }

    /**
     * Generates a deterministic RFC 4122 §4.3 SHA-1 UUID v5 from a namespace UUID and UTF-8 name.
     */
    public static UUID generate(UUID namespace, String name) {
        Objects.requireNonNull(namespace, "namespace must not be null");
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }

        MessageDigest sha1;
        try {
            sha1 = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-1 algorithm unavailable", ex);
        }

        sha1.update(toBytes(namespace));
        sha1.update(name.getBytes(StandardCharsets.UTF_8));
        byte[] hash = sha1.digest();

        // Set version 5 (0101) and IETF RFC 4122 variant (10)
        hash[6] = (byte) ((hash[6] & 0x0F) | 0x50);
        hash[8] = (byte) ((hash[8] & 0x3F) | 0x80);

        long msb = bytesToLong(hash, 0);
        long lsb = bytesToLong(hash, 8);
        return new UUID(msb, lsb);
    }

    private static byte[] toBytes(UUID uuid) {
        byte[] bytes = new byte[16];
        long msb = uuid.getMostSignificantBits();
        long lsb = uuid.getLeastSignificantBits();
        for (int i = 7; i >= 0; i--) {
            bytes[i] = (byte) (msb & 0xFFL);
            msb >>>= 8;
        }
        for (int i = 15; i >= 8; i--) {
            bytes[i] = (byte) (lsb & 0xFFL);
            lsb >>>= 8;
        }
        return bytes;
    }

    private static long bytesToLong(byte[] bytes, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (bytes[offset + i] & 0xFFL);
        }
        return value;
    }
}
