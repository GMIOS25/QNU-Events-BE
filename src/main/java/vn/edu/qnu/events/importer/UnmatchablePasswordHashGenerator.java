package vn.edu.qnu.events.importer;

import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Generates cryptographically unmatchable 60-character {@code $2a$12$} BCrypt-format password hashes
 * in sub-millisecond time for bulk-provisioned accounts awaiting activation or Google SSO.
 */
@Component
public class UnmatchablePasswordHashGenerator {

    private static final int BCRYPT_COST = 12;
    private static final int BCRYPT_DIGEST_LENGTH = 31;
    private static final char[] BCRYPT_BASE64_ALPHABET =
            "./ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * Produces a unique 60-character {@code $2a$12$<22-salt><31-digest>} string that conforms to
     * Spring Security's BCrypt format while being mathematically unmatchable by any raw password.
     */
    public String generate() {
        String salt = BCrypt.gensalt(BCRYPT_COST, SECURE_RANDOM);
        StringBuilder hash = new StringBuilder(salt.length() + BCRYPT_DIGEST_LENGTH);
        hash.append(salt);
        for (int i = 0; i < BCRYPT_DIGEST_LENGTH - 1; i++) {
            hash.append(BCRYPT_BASE64_ALPHABET[SECURE_RANDOM.nextInt(BCRYPT_BASE64_ALPHABET.length)]);
        }
        // BCrypt.encode_base64 always emits a 31st digest character whose 6-bit index has low 2 bits == 0.
        // Selecting an index with (idx & 0x03) != 0 preserves BCrypt syntax while guaranteeing no password matches.
        int lastIdx;
        do {
            lastIdx = SECURE_RANDOM.nextInt(BCRYPT_BASE64_ALPHABET.length);
        } while ((lastIdx & 0x03) == 0);
        hash.append(BCRYPT_BASE64_ALPHABET[lastIdx]);
        return hash.toString();
    }
}
