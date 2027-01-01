package vn.edu.qnu.events.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * SMTP email adapter activated only when {@code app.mail.provider=smtp}.
 */
@Component
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "smtp")
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);
    private static final int MAX_LOG_SUBJECT_LENGTH = 48;

    private final JavaMailSender mailSender;
    private final String fromAddress;

    public SmtpEmailSender(
            JavaMailSender mailSender,
            @Value("${app.mail.from:}") String fromAddress,
            @Value("${spring.mail.host:}") String mailHost) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender must not be null");
        this.fromAddress = requireConfigured(fromAddress, "app.mail.from");
        requireConfigured(mailHost, "spring.mail.host");
    }

    @Override
    public void send(EmailMessage message) {
        String recipientDomain = extractRecipientDomain(message.recipient());
        String truncatedSubject = truncateSubject(message.subject());
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, false, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress);
            helper.setTo(message.recipient());
            helper.setSubject(message.subject());
            helper.setText(message.text(), false);
            mailSender.send(mimeMessage);
            log.info("Email sent: provider=smtp recipientDomain={} subject={}", recipientDomain, truncatedSubject);
        } catch (MessagingException ex) {
            log.error("Failed to prepare email: provider=smtp recipientDomain={} subject={} errorType={}",
                    recipientDomain, truncatedSubject, ex.getClass().getSimpleName());
            throw new MailPreparationException("Failed to prepare SMTP email message", ex);
        } catch (MailException ex) {
            // R7: Never log exception message/cause, body, URLs, or tokens on SMTP failure.
            log.error("Failed to send email: provider=smtp recipientDomain={} subject={} errorType={}",
                    recipientDomain, truncatedSubject, ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private static String requireConfigured(String value, String propertyName) {
        if (value == null || value.isBlank() || value.toUpperCase(Locale.ROOT).contains("CHANGE_ME")) {
            throw new IllegalStateException(
                    propertyName + " must be configured and must not contain CHANGE_ME when app.mail.provider=smtp");
        }
        return value.trim();
    }

    private static String extractRecipientDomain(String recipient) {
        if (recipient == null) {
            return "unknown";
        }
        int atIndex = recipient.lastIndexOf('@');
        if (atIndex < 0 || atIndex == recipient.length() - 1) {
            return "unknown";
        }
        return sanitizeForLog(recipient.substring(atIndex + 1));
    }

    private static String truncateSubject(String subject) {
        String sanitized = sanitizeForLog(subject);
        if (sanitized.length() <= MAX_LOG_SUBJECT_LENGTH) {
            return sanitized;
        }
        return sanitized.substring(0, MAX_LOG_SUBJECT_LENGTH) + "...";
    }

    private static String sanitizeForLog(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.replace('\r', ' ').replace('\n', ' ').trim();
    }
}
