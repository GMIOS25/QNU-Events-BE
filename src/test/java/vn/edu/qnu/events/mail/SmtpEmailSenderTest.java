package vn.edu.qnu.events.mail;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmtpEmailSenderTest {

    private static final String SECRET_TOKEN = "eyJhbGciOi-secret-reset-token-987654321";
    private static final String SECRET_URL =
            "https://qnuevents.cuog-hub.me/set-password?token=" + SECRET_TOKEN + "&purpose=PASSWORD_RESET";

    @ParameterizedTest
    @CsvSource({
            "'', smtp.example.edu.vn",
            "'   ', smtp.example.edu.vn",
            "'CHANGE_ME', smtp.example.edu.vn",
            "'change_me@example.edu.vn', smtp.example.edu.vn",
            "'noreply@qnu.edu.vn', ''",
            "'noreply@qnu.edu.vn', '   '",
            "'noreply@qnu.edu.vn', 'CHANGE_ME.example.com'",
            "'noreply@qnu.edu.vn', 'smtp.change_me.local'"
    })
    void rejectsBlankOrPlaceholderConfig(String fromAddress, String mailHost) {
        JavaMailSender mailSender = mock(JavaMailSender.class);

        assertThatThrownBy(() -> new SmtpEmailSender(mailSender, fromAddress, mailHost))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sendsUtf8VietnameseMimeMessage() throws MessagingException, IOException {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        SmtpEmailSender sender = new SmtpEmailSender(mailSender, "noreply@qnu.edu.vn", "smtp.qnu.edu.vn");
        String subject = "Đặt lại mật khẩu QNU-Events";
        String body = "Xin chào Nguyễn Văn Ánh,\nVui lòng mở liên kết để đặt lại mật khẩu:\n" + SECRET_URL;

        sender.send(new EmailMessage("sv001@st.qnu.edu.vn", subject, body));

        verify(mailSender).send(mimeMessage);
        mimeMessage.saveChanges();
        assertThat(mimeMessage.getFrom()).extracting(Address::toString).containsExactly("noreply@qnu.edu.vn");
        assertThat(mimeMessage.getRecipients(Message.RecipientType.TO))
                .extracting(Address::toString)
                .containsExactly("sv001@st.qnu.edu.vn");
        assertThat(mimeMessage.getSubject()).isEqualTo(subject);
        assertThat(mimeMessage.getContentType()).containsIgnoringCase("text/plain").containsIgnoringCase("UTF-8");
        assertThat(mimeMessage.getContent()).isEqualTo(body);

        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        mimeMessage.writeTo(raw);
        String serialized = raw.toString(StandardCharsets.UTF_8);
        assertThat(serialized).containsIgnoringCase("UTF-8");

        MimeMessage reparsed = new MimeMessage(
                Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.toByteArray()));
        assertThat(reparsed.getSubject()).isEqualTo(subject);
        assertThat(reparsed.getContentType()).containsIgnoringCase("text/plain").containsIgnoringCase("UTF-8");
        assertThat(String.valueOf(reparsed.getContent()).replace("\r\n", "\n")).isEqualTo(body);
    }

    @Test
    void neverLogsBodyOrTokenOnSuccessOrMailException() {
        Logger logger = (Logger) LoggerFactory.getLogger(SmtpEmailSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            JavaMailSender mailSender = mock(JavaMailSender.class);
            when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
            SmtpEmailSender sender = new SmtpEmailSender(mailSender, "noreply@qnu.edu.vn", "smtp.qnu.edu.vn");
            EmailMessage message = new EmailMessage(
                    "sv001@st.qnu.edu.vn",
                    "QNU-Events: Đặt lại mật khẩu",
                    "Vui lòng nhấn liên kết sau: " + SECRET_URL);

            // Success path
            sender.send(message);

            // Failure path: MailSendException itself echoes sensitive URL/token
            doThrow(new MailSendException("SMTP relay rejected payload containing " + SECRET_URL))
                    .when(mailSender)
                    .send(any(MimeMessage.class));

            assertThatThrownBy(() -> sender.send(message))
                    .isInstanceOf(MailSendException.class);

            assertThat(appender.list).hasSize(2);
            for (ILoggingEvent event : appender.list) {
                String formatted = event.getFormattedMessage();
                assertThat(formatted)
                        .contains("provider=smtp")
                        .doesNotContain(SECRET_TOKEN)
                        .doesNotContain(SECRET_URL)
                        .doesNotContain("Vui lòng nhấn liên kết")
                        .doesNotContain("sv001@st.qnu.edu.vn");
                assertThat(event.getThrowableProxy()).isNull();
            }
            assertThat(appender.list.getFirst().getFormattedMessage()).contains("st.qnu.edu.vn");
            assertThat(appender.list.getLast().getFormattedMessage()).contains("st.qnu.edu.vn");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void conditionalBeanSwitchesBetweenFileAndSmtp() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withPropertyValues("app.mail.outbox-dir=" + System.getProperty("java.io.tmpdir") + "/qnu-events-test-outbox")
                .withUserConfiguration(MailTestConfiguration.class, FileEmailSender.class, SmtpEmailSender.class);

        runner.run(context -> {
            assertThat(context).hasSingleBean(EmailSender.class);
            assertThat(context).hasSingleBean(FileEmailSender.class);
            assertThat(context).doesNotHaveBean(SmtpEmailSender.class);
        });

        runner.withPropertyValues("app.mail.provider=file").run(context -> {
            assertThat(context).hasSingleBean(EmailSender.class);
            assertThat(context).hasSingleBean(FileEmailSender.class);
            assertThat(context).doesNotHaveBean(SmtpEmailSender.class);
        });

        runner.withPropertyValues(
                "app.mail.provider=smtp",
                "app.mail.from=noreply@qnu.edu.vn",
                "spring.mail.host=smtp.qnu.edu.vn"
        ).run(context -> {
            assertThat(context).hasSingleBean(EmailSender.class);
            assertThat(context).hasSingleBean(SmtpEmailSender.class);
            assertThat(context).doesNotHaveBean(FileEmailSender.class);
        });

        runner.withPropertyValues(
                "app.mail.provider=smtp",
                "app.mail.from=CHANGE_ME",
                "spring.mail.host=smtp.qnu.edu.vn"
        ).run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    static class MailTestConfiguration {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2027-01-01T10:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        JavaMailSender javaMailSender() {
            return mock(JavaMailSender.class);
        }
    }
}
