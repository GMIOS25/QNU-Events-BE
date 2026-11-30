package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalPrivateFsEvidenceStorageTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("put / exists / get / delete hoạt động đúng chu trình trên thư mục cục bộ riêng tư")
    void putExistsGetDeleteRoundTrip() {
        Path evidenceRoot = tempRoot.resolve("private-evidence");
        EvidenceStoragePort storage = new LocalPrivateFsEvidenceStorage(evidenceRoot.toString());

        String key = "evt-001_std-001_evidence.jpg";
        byte[] content = "fake-jpeg-bytes".getBytes(StandardCharsets.UTF_8);

        assertThat(storage.exists(key)).isFalse();
        assertThat(storage.get(key)).isEmpty();
        assertThat(storage.delete(key)).isFalse();

        storage.put(key, content);

        assertThat(storage.exists(key)).isTrue();
        assertThat(storage.get(key)).contains(content);
        assertThat(Files.exists(evidenceRoot.resolve(key))).isTrue();

        assertThat(storage.delete(key)).isTrue();
        assertThat(storage.exists(key)).isFalse();
        assertThat(storage.get(key)).isEmpty();
        assertThat(storage.delete(key)).isFalse();
    }

    @Test
    @DisplayName("Chặn từ chối khóa rỗng, path traversal (../, ..\\, /), đường dẫn tuyệt đối và thoát symlink")
    void rejectsBlankInvalidKeysAndPathTraversal() throws IOException {
        Path evidenceRoot = tempRoot.resolve("private-evidence");
        Path outsideDir = tempRoot.resolve("outside");
        Files.createDirectories(outsideDir);
        Path outsideFile = outsideDir.resolve("secret.txt");
        Files.writeString(outsideFile, "top-secret");

        LocalPrivateFsEvidenceStorage storage = new LocalPrivateFsEvidenceStorage(evidenceRoot.toString());

        List<String> invalidKeys = List.of(
                "",
                "   ",
                ".",
                "..",
                "../escape.jpg",
                "..\\escape.jpg",
                "nested/file.jpg",
                "nested\\file.jpg",
                "/abs/path.jpg",
                "C:\\abs\\path.jpg",
                "%2e%2e%2fescape.jpg",
                "bad\0byte.jpg",
                "space not allowed.jpg"
        );

        for (String invalidKey : invalidKeys) {
            assertThatThrownBy(() -> storage.put(invalidKey, new byte[]{1, 2, 3}))
                    .as("put should reject key '%s'", invalidKey)
                    .isInstanceOf(EvidenceStorageException.class);
            assertThatThrownBy(() -> storage.get(invalidKey))
                    .as("get should reject key '%s'", invalidKey)
                    .isInstanceOf(EvidenceStorageException.class);
            assertThatThrownBy(() -> storage.exists(invalidKey))
                    .as("exists should reject key '%s'", invalidKey)
                    .isInstanceOf(EvidenceStorageException.class);
            assertThatThrownBy(() -> storage.delete(invalidKey))
                    .as("delete should reject key '%s'", invalidKey)
                    .isInstanceOf(EvidenceStorageException.class);
        }

        // Verify symlink escape rejection when OS permits symlink creation
        Files.createDirectories(evidenceRoot);
        Path symlinkInsideRoot = evidenceRoot.resolve("link-escape.jpg");
        try {
            Files.createSymbolicLink(symlinkInsideRoot, outsideFile);
            assertThatThrownBy(() -> storage.get("link-escape.jpg"))
                    .isInstanceOf(EvidenceStorageException.class);
            assertThatThrownBy(() -> storage.put("link-escape.jpg", new byte[]{9, 9}))
                    .isInstanceOf(EvidenceStorageException.class);
        } catch (FileSystemException | UnsupportedOperationException | SecurityException ignored) {
            // Unprivileged Windows environments without Developer Mode cannot create symlinks
        }
    }
}
