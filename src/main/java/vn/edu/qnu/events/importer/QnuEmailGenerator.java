package vn.edu.qnu.events.importer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates canonical QNU institutional emails ({@code <lastNameSlug><studentCode>@st.qnu.edu.vn})
 * and validates both QNU allowlisted emails and student personal emails.
 */
@Component
public class QnuEmailGenerator {

    private static final String DEFAULT_QNU_DOMAIN = "st.qnu.edu.vn";
    private static final int MAX_QNU_EMAIL_LENGTH = 255;
    private static final int MAX_PERSONAL_EMAIL_LENGTH = 150;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern NON_ASCII_LOWER = Pattern.compile("[^a-z]");
    private static final Pattern LOCAL_PART_PATTERN = Pattern.compile(
            "^[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*$"
    );
    private static final Pattern DOMAIN_LABEL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$"
    );
    private static final Pattern TLD_PATTERN = Pattern.compile("^[A-Za-z]{2,63}$");

    private final Set<String> allowedDomains;

    public QnuEmailGenerator() {
        this(List.of("st.qnu.edu.vn", "qnu.edu.vn"));
    }

    @Autowired
    public QnuEmailGenerator(
            @Value("${app.security.google-allowed-domains:st.qnu.edu.vn,qnu.edu.vn}") List<String> allowedDomains
    ) {
        Set<String> normalized = new LinkedHashSet<>();
        if (allowedDomains != null) {
            for (String domain : allowedDomains) {
                if (domain != null && !domain.isBlank()) {
                    normalized.add(domain.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        this.allowedDomains = Set.copyOf(normalized);
    }

    /**
     * Generates {@code <lastWordAsciiSlug><studentCode>@st.qnu.edu.vn}, preserving leading zeros
     * in {@code studentCode}.
     */
    public String generate(String fullName, String studentCode) {
        String trimmedCode = studentCode == null ? "" : studentCode.trim();
        if (trimmedCode.isEmpty()) {
            throw new IllegalArgumentException("studentCode must not be blank");
        }
        String slug = resolveNameSlug(fullName);
        return slug + trimmedCode + "@" + DEFAULT_QNU_DOMAIN;
    }

    /**
     * Validates an explicit QNU email: RFC syntax, max length 255, and exact domain match in
     * {@code app.security.google-allowed-domains}.
     */
    public boolean isValidAllowedQnuEmail(String email) {
        if (!isValidEmailSyntax(email, MAX_QNU_EMAIL_LENGTH)) {
            return false;
        }
        int atIndex = email.indexOf('@');
        String domain = email.substring(atIndex + 1).toLowerCase(Locale.ROOT);
        return allowedDomains.contains(domain);
    }

    /**
     * Validates a student's personal email: RFC syntax and max length 150.
     */
    public boolean isValidPersonalEmail(String email) {
        return isValidEmailSyntax(email, MAX_PERSONAL_EMAIL_LENGTH);
    }

    private static String resolveNameSlug(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "sv";
        }
        String nfc = Normalizer.normalize(fullName, Normalizer.Form.NFC).trim();
        String collapsed = WHITESPACE.matcher(nfc).replaceAll(" ");
        int lastSpace = collapsed.lastIndexOf(' ');
        String lastToken = lastSpace >= 0 ? collapsed.substring(lastSpace + 1) : collapsed;

        String slug = toAsciiSlug(lastToken);
        if (!slug.isEmpty()) {
            return slug;
        }
        String fullSlug = toAsciiSlug(collapsed);
        return fullSlug.isEmpty() ? "sv" : fullSlug;
    }

    private static String toAsciiSlug(String input) {
        // Vietnamese 'đ'/'Đ' does not decompose under NFD, so convert it explicitly before stripping marks.
        String replaced = input.replace('đ', 'd').replace('Đ', 'd');
        String nfd = Normalizer.normalize(replaced, Normalizer.Form.NFD);
        String withoutDiacritics = COMBINING_MARKS.matcher(nfd).replaceAll("");
        String lower = withoutDiacritics.toLowerCase(Locale.ROOT);
        return NON_ASCII_LOWER.matcher(lower).replaceAll("");
    }

    private static boolean isValidEmailSyntax(String email, int maxLength) {
        if (email == null || email.isEmpty() || email.length() > maxLength) {
            return false;
        }
        int atIndex = email.indexOf('@');
        if (atIndex <= 0 || atIndex != email.lastIndexOf('@') || atIndex == email.length() - 1) {
            return false;
        }
        String localPart = email.substring(0, atIndex);
        String domain = email.substring(atIndex + 1);
        if (localPart.length() > 64 || domain.length() > 253) {
            return false;
        }
        if (!LOCAL_PART_PATTERN.matcher(localPart).matches()) {
            return false;
        }
        String[] labels = domain.split("\\.", -1);
        if (labels.length < 2) {
            return false;
        }
        for (String label : labels) {
            if (!DOMAIN_LABEL_PATTERN.matcher(label).matches()) {
                return false;
            }
        }
        return TLD_PATTERN.matcher(labels[labels.length - 1]).matches();
    }
}
