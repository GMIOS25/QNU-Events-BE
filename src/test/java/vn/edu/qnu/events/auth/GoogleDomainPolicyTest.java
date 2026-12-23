package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GoogleDomainPolicyTest {

    private final GoogleDomainPolicy policy = new GoogleDomainPolicy("st.qnu.edu.vn, qnu.edu.vn");

    @Test
    @DisplayName("Chấp nhận đúng các domain trong APP_GOOGLE_ALLOWED_DOMAINS (không phân biệt hoa thường/khoảng trắng)")
    void acceptsExactAllowedDomains() {
        assertThat(policy.isAllowedEmail("sv001@st.qnu.edu.vn", "st.qnu.edu.vn")).isTrue();
        assertThat(policy.isAllowedEmail("  Cuong4651050034@ST.QNU.EDU.VN ", null)).isTrue();
        assertThat(policy.isAllowedEmail("owner01@qnu.edu.vn", "qnu.edu.vn")).isTrue();
        assertThat(policy.isAllowedEmail("cvht01@QNU.EDU.VN", "")).isTrue();
    }

    @Test
    @DisplayName("QE-168: Chặn subdomain giả mạo (evil.st.qnu.edu.vn), domain giả (fakeqnu.edu.vn) và Gmail cá nhân (cấm endsWith)")
    void rejectsSpoofedSubdomainsAndNonQnuDomains() {
        assertThat(policy.isAllowedEmail("attacker@evil.st.qnu.edu.vn", null)).isFalse();
        assertThat(policy.isAllowedEmail("attacker@sub.qnu.edu.vn", "sub.qnu.edu.vn")).isFalse();
        assertThat(policy.isAllowedEmail("attacker@fakeqnu.edu.vn", null)).isFalse();
        assertThat(policy.isAllowedEmail("attacker@st.qnu.edu.vn.evil.com", null)).isFalse();
        assertThat(policy.isAllowedEmail("student@gmail.com", null)).isFalse();
        assertThat(policy.isAllowedEmail("a@b@st.qnu.edu.vn", null)).isFalse();
        assertThat(policy.isAllowedEmail("@st.qnu.edu.vn", null)).isFalse();
        assertThat(policy.isAllowedEmail("sv001@st.qnu.edu.vn", "evil.st.qnu.edu.vn")).isFalse();
        assertThat(policy.isAllowedEmail("invalid-email", null)).isFalse();
        assertThat(policy.isAllowedEmail(null, null)).isFalse();
    }
}
