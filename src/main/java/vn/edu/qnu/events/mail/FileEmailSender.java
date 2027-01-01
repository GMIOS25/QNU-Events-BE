package vn.edu.qnu.events.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Adapter cho môi trường dev: mỗi email thành một tệp `.eml` trong thư mục outbox, đặt ngoài repo theo mặc định.
 * Tệp chứa liên kết còn hiệu lực nên không được đưa vào repo hay chia sẻ.
 */
@Component
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "file", matchIfMissing = true)
public class FileEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(FileEmailSender.class);
    private static final String DEFAULT_OUTBOX_DIR = System.getProperty("java.io.tmpdir") + "/qnu-events/mail-outbox";
    // Độ rộng cố định để thứ tự chữ của tên tệp trùng thứ tự gửi
    private static final DateTimeFormatter FILE_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);

    private final Path outboxDir;
    private final Clock clock;
    private final AtomicLong sequence = new AtomicLong();

    public FileEmailSender(@Value("${app.mail.outbox-dir}") String outboxDir, Clock clock) {
        // Biến môi trường đặt rỗng sẽ biến thành thư mục hiện hành (thường là gốc repo), nên rơi về mặc định
        this.outboxDir = Path.of(outboxDir == null || outboxDir.isBlank() ? DEFAULT_OUTBOX_DIR : outboxDir);
        this.clock = clock;
    }

    @Override
    public void send(EmailMessage message) {
        Instant now = Instant.now(clock);
        String fileName = FILE_TIMESTAMP.format(now) + "-" + String.format("%012d", sequence.incrementAndGet()) + ".eml";
        String content = "To: " + message.recipient() + "\n"
                + "Subject: " + message.subject() + "\n"
                + "Date: " + DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC).format(now) + "\n"
                + "MIME-Version: 1.0\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "Content-Transfer-Encoding: 8bit\n"
                + "\n"
                + message.text() + "\n";
        try {
            Files.createDirectories(outboxDir);
            Files.writeString(outboxDir.resolve(fileName), content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        log.info("Email written to the dev outbox: file={}", fileName);
    }
}
