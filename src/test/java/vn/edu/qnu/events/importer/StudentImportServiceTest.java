package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class StudentImportServiceTest {

    private StudentImportService service;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        QnuEmailGenerator emailGenerator = new QnuEmailGenerator();
        service = new StudentImportService(
                new StudentFileParser(),
                emailGenerator,
                new StudentRowValidator(emailGenerator),
                mock(StudentImportRepository.class),
                mock(UnmatchablePasswordHashGenerator.class),
                new StudentTemplateGenerator(),
                mock(AuditService.class),
                mock(PlatformTransactionManager.class),
                Clock.systemUTC()
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("generateTemplate từ chối caller chưa đăng nhập với UNAUTHENTICATED")
    void generateTemplateRejectsAnonymous() {
        assertThatThrownBy(() -> service.generateTemplate("csv"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);
    }

    @Test
    @DisplayName("generateTemplate từ chối caller không phải SYSTEM_ADMIN với FORBIDDEN (defense-in-depth)")
    void generateTemplateRejectsNonSystemAdmin() {
        authenticateAs("ROLE_EVENT_OWNER");
        assertThatThrownBy(() -> service.generateTemplate("csv"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        authenticateAs("ROLE_STUDENT");
        assertThatThrownBy(() -> service.generateTemplate("xlsx"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("generateTemplate cho phép SYSTEM_ADMIN tải mẫu CSV và XLSX")
    void generateTemplateAllowsSystemAdmin() {
        authenticateAs("ROLE_SYSTEM_ADMIN");

        byte[] csv = service.generateTemplate("csv");
        byte[] xlsx = service.generateTemplate("xlsx");

        assertThat(csv).isNotEmpty();
        assertThat(xlsx).isNotEmpty();
    }

    private static void authenticateAs(String role) {
        var auth = new UsernamePasswordAuthenticationToken(
                UUID.randomUUID().toString(),
                "N/A",
                List.of(new SimpleGrantedAuthority(role))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
