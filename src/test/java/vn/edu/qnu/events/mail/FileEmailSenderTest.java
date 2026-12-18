package vn.edu.qnu.events.mail;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileEmailSenderTest {

    @TempDir
    Path tempDir;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-18T16:00:00Z"), ZoneOffset.UTC);

    @Test
    void writesOneMessagePerSendIntoAMissingDirectoryWithRawUtf8HeadersAndTheBody() throws IOException {
        Path outbox = tempDir.resolve("mail-outbox");
        FileEmailSender sender = new FileEmailSender(outbox.toString(), clock);

        sender.send(new EmailMessage(
                "sv001@st.qnu.edu.vn",
                "QNU-Events: Đặt lại mật khẩu",
                "Đặt lại mật khẩu tại:\nhttp://localhost:5173/set-password?token=abc"));

        List<Path> files = messagesIn(outbox);
        assertThat(files).hasSize(1);
        String content = Files.readString(files.getFirst(), StandardCharsets.UTF_8);
        assertThat(content)
                .startsWith("To: sv001@st.qnu.edu.vn\n")
                .contains("Subject: QNU-Events: Đặt lại mật khẩu\n")
                .contains("MIME-Version: 1.0\n")
                .contains("Content-Type: text/plain; charset=UTF-8\n")
                .endsWith("\n\nĐặt lại mật khẩu tại:\nhttp://localhost:5173/set-password?token=abc\n");
    }

    @Test
    void fileNamesKeepMessagesInSendingOrder() throws IOException {
        Path outbox = tempDir.resolve("mail-outbox");
        FileEmailSender sender = new FileEmailSender(outbox.toString(), clock);
        List<String> recipients = List.of("a@st.qnu.edu.vn", "b@st.qnu.edu.vn", "c@st.qnu.edu.vn");

        for (String recipient : recipients) {
            sender.send(new EmailMessage(recipient, "QNU-Events: Kích hoạt tài khoản", "body"));
        }

        List<Path> byName = messagesIn(outbox).stream()
                .sorted((first, second) -> first.getFileName().compareTo(second.getFileName()))
                .toList();
        assertThat(byName).hasSize(recipients.size());
        for (int i = 0; i < recipients.size(); i++) {
            assertThat(Files.readString(byName.get(i), StandardCharsets.UTF_8))
                    .as("message #%d sent", i + 1)
                    .startsWith("To: " + recipients.get(i) + "\n");
        }
    }

    private static List<Path> messagesIn(Path outbox) throws IOException {
        if (!Files.isDirectory(outbox)) {
            return List.of();
        }
        try (var files = Files.list(outbox)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".eml")).toList();
        }
    }
}
