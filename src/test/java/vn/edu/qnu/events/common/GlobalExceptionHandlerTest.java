package vn.edu.qnu.events.common;

import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    @DisplayName("MethodArgumentTypeMismatchException (vd: UUID không hợp lệ) -> 400 VALIDATION_FAILED")
    void handleTypeMismatchReturns400() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "not-a-uuid", UUID.class, "id", null, new IllegalArgumentException("Invalid UUID")
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "trace-123");

        ResponseEntity<ApiError> response = handler.handleTypeMismatch(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().traceId()).isEqualTo("trace-123");
        assertThat(response.getBody().details()).containsKey("fields");
        @SuppressWarnings("unchecked")
        Map<String, String> fields = (Map<String, String>) response.getBody().details().get("fields");
        assertThat(fields).containsKey("id");
    }

    @Test
    @DisplayName("InvalidDataAccessApiUsageException (sort field sai) -> 400 VALIDATION_FAILED")
    void handleInvalidQueryUsageReturns400() {
        InvalidDataAccessApiUsageException ex = new InvalidDataAccessApiUsageException("No property 'invalidField' found");
        ResponseEntity<ApiError> response = handler.handleInvalidQueryUsage(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("OptimisticLockingFailure -> 409 VERSION_CONFLICT")
    void handleOptimisticLockReturns409() {
        ObjectOptimisticLockingFailureException springEx =
                new ObjectOptimisticLockingFailureException("Event", UUID.randomUUID());
        ResponseEntity<ApiError> r1 = handler.handleOptimisticLockingFailure(springEx, new MockHttpServletRequest());
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(r1.getBody()).isNotNull();
        assertThat(r1.getBody().code()).isEqualTo("VERSION_CONFLICT");

        OptimisticLockException jpaEx = new OptimisticLockException("Concurrent edit");
        ResponseEntity<ApiError> r2 = handler.handleOptimisticLockingFailure(jpaEx, new MockHttpServletRequest());
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(r2.getBody()).isNotNull();
        assertThat(r2.getBody().code()).isEqualTo("VERSION_CONFLICT");
    }

    @Test
    @DisplayName("DataIntegrityViolationException -> 409 VERSION_CONFLICT không lộ SQL / constraint")
    void handleDataIntegrityViolationReturns409WithoutSqlLeak() throws Exception {
        @RestController
        class BrokenController {
            @GetMapping("/integrity")
            String fail() {
                throw new DataIntegrityViolationException(
                        "could not execute statement [ERROR: duplicate key value violates unique constraint \"uq_app_user_email_lower\"]"
                );
            }
        }

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new BrokenController())
                .setControllerAdvice(handler)
                .build();

        String body = mvc.perform(get("/integrity"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).doesNotContain("duplicate key", "uq_app_user_email_lower", "statement");
    }

    @Test
    @DisplayName("describeDataIntegrityViolation chỉ giữ sqlState/constraintName, không rò PII từ PG Detail")
    void describeDataIntegrityViolationOmitsRawPostgresDetailPii() {
        java.sql.SQLException pgEx = new java.sql.SQLException(
                "ERROR: duplicate key value violates unique constraint \"uq_app_user_email_lower\"\n"
                        + "  Detail: Key (lower(email))=(cuong4651050034@st.qnu.edu.vn) already exists.",
                "23505"
        );
        org.hibernate.exception.ConstraintViolationException hibernateEx =
                new org.hibernate.exception.ConstraintViolationException("could not execute statement", pgEx, "uq_app_user_email_lower");
        DataIntegrityViolationException springEx = new DataIntegrityViolationException("wrapper", hibernateEx);

        String summary = GlobalExceptionHandler.describeDataIntegrityViolation(springEx);

        assertThat(summary).contains("sqlState=23505").contains("constraint=uq_app_user_email_lower");
        assertThat(summary).doesNotContain("cuong4651050034", "st.qnu.edu.vn", "already exists");
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException trên /attendance/evidence -> 422 INVALID_EVIDENCE_FILE")
    void handleMaxUploadSizeExceededReturns422ForEvidencePath() {
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(10L * 1024 * 1024);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/evidence");

        ResponseEntity<ApiError> response = handler.handleMaxUploadSizeExceeded(ex, request);

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("INVALID_EVIDENCE_FILE");
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException trên tất cả 5 endpoint /api/v1/admin/imports/* -> 413 FILE_TOO_LARGE")
    void handleMaxUploadSizeExceededReturns413ForAllAdminImportPaths() {
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(10L * 1024 * 1024);

        for (String uri : new String[]{
                "/api/v1/admin/imports/students", "/api/v1/admin/imports/students/",
                "/api/v1/admin/imports/departments", "/api/v1/admin/imports/departments/",
                "/api/v1/admin/imports/specializations", "/api/v1/admin/imports/specializations/",
                "/api/v1/admin/imports/intake-programs", "/api/v1/admin/imports/intake-programs/",
                "/api/v1/admin/imports/classes", "/api/v1/admin/imports/classes/"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            request.addHeader("X-Request-Id", "import-413-trace");

            ResponseEntity<ApiError> response = handler.handleMaxUploadSizeExceeded(ex, request);

            assertThat(response.getStatusCode().value()).isEqualTo(413);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().code()).isEqualTo("FILE_TOO_LARGE");
            assertThat(response.getBody().message()).isEqualTo("Kích thước tệp vượt quá giới hạn 10MB.");
            assertThat(response.getBody().traceId()).isEqualTo("import-413-trace");
        }
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException trên endpoint multipart khác -> 400 VALIDATION_FAILED (không gắn cứng INVALID_EVIDENCE_FILE)")
    void handleMaxUploadSizeExceededReturns400ForOtherMultipartPaths() {
        MaxUploadSizeExceededException ex = new MaxUploadSizeExceededException(10L * 1024 * 1024);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/admin/students/import");

        ResponseEntity<ApiError> response = handler.handleMaxUploadSizeExceeded(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("MultipartException -> 400 VALIDATION_FAILED")
    void handleMultipartExceptionReturns400() {
        MultipartException ex = new MultipartException("Broken multipart boundary");

        ResponseEntity<ApiError> response = handler.handleMultipartException(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }
}
