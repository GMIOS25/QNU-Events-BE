package vn.edu.qnu.events.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Enforces exact QNU domain allowlist matching against {@code APP_GOOGLE_ALLOWED_DOMAINS}
 * (explicitly rejecting {@code endsWith} spoofs such as {@code evil.st.qnu.edu.vn} or {@code fakeqnu.edu.vn}).
 */
@Component
public class GoogleDomainPolicy {

    private final Set<String> allowedDomains;

    public GoogleDomainPolicy(
            @Value("${app.security.google-allowed-domains:st.qnu.edu.vn,qnu.edu.vn}") String rawAllowedDomains
    ) {
        if (rawAllowedDomains == null || rawAllowedDomains.isBlank()) {
            this.allowedDomains = Set.of("st.qnu.edu.vn", "qnu.edu.vn");
        } else {
            this.allowedDomains = Arrays.stream(rawAllowedDomains.split(","))
                    .map(String::trim)
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    public Set<String> getAllowedDomains() {
        return allowedDomains;
    }

    public String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public String extractDomain(String email) {
        if (email == null) {
            return null;
        }
        String normalized = normalizeEmail(email);
        int at = normalized.indexOf('@');
        if (at <= 0 || at != normalized.lastIndexOf('@') || at >= normalized.length() - 1) {
            return null;
        }
        return normalized.substring(at + 1);
    }

    public boolean isAllowedEmail(String email, String hostedDomain) {
        String domain = extractDomain(email);
        if (domain == null || !allowedDomains.contains(domain)) {
            return false;
        }
        if (hostedDomain != null && !hostedDomain.isBlank()) {
            String normalizedHd = hostedDomain.trim().toLowerCase(Locale.ROOT);
            if (!allowedDomains.contains(normalizedHd)) {
                return false;
            }
        }
        return true;
    }
}
