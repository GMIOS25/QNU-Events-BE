package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class UnmatchablePasswordHashGeneratorTest {

    private static final Pattern BCRYPT_12_PATTERN = Pattern.compile("^\\$2a\\$12\\$[./A-Za-z0-9]{53}$");

    private final UnmatchablePasswordHashGenerator generator = new UnmatchablePasswordHashGenerator();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);

    @Test
    @DisplayName("Sinh hash đúng định dạng BCrypt cost 12 dài 60 ký tự và duy nhất mỗi lần gọi")
    void generatesUnique60CharBcrypt12Hashes() {
        Set<String> hashes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String hash = generator.generate();
            assertThat(hash)
                    .hasSize(60)
                    .matches(BCRYPT_12_PATTERN);
            assertThat(encoder.upgradeEncoding(hash)).isFalse();
            hashes.add(hash);
        }
        assertThat(hashes).hasSize(100);
    }

    @Test
    @DisplayName("BCryptPasswordEncoder(12).matches luôn trả về false không ngoại lệ với mọi mật khẩu thử")
    void bcryptMatchesReturnsFalseSafelyForCandidatePasswords() {
        String hash = generator.generate();

        assertThat(encoder.matches("", hash)).isFalse();
        assertThat(encoder.matches("Demo@12345", hash)).isFalse();
        assertThat(encoder.matches("4651050001", hash)).isFalse();
        assertThat(encoder.matches("password", hash)).isFalse();
        assertThat(encoder.matches("a".repeat(72), hash)).isFalse();
    }

    @Test
    @DisplayName("Sinh 3.000 hash trong thời gian dưới 1 giây phục vụ import hàng loạt")
    void generates3000HashesWellUnderOneSecond() {
        long startNanos = System.nanoTime();
        for (int i = 0; i < 3_000; i++) {
            String hash = generator.generate();
            assertThat(hash).hasSize(60);
        }
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        assertThat(elapsedMillis).isLessThan(1_000L);
    }
}
