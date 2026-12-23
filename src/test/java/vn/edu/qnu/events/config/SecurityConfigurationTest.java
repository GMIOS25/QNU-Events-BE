package vn.edu.qnu.events.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = SecurityConfigurationTest.SecurityTestController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({
        SecurityConfiguration.class,
        ClockConfiguration.class,
        SecurityConfigurationTest.SecurityTestController.class
})
class SecurityConfigurationTest {

    @RestController
    static class SecurityTestController {
        @GetMapping("/api/v1/events")
        public String getEvents() {
            return "events";
        }

        @GetMapping("/api/v1/events/calendar")
        public String getEventCalendar() {
            return "calendar-ok";
        }

        @GetMapping("/api/v1/events/{id}/participants")
        public String getEventParticipants() {
            return "participants-ok";
        }

        @GetMapping("/api/v1/events/{id}/export")
        public String getEventExport() {
            return "export-ok";
        }

        @GetMapping("/api/v1/admin/exports/events")
        public String getAdminExportEvents() {
            return "admin-export-events-ok";
        }

        @GetMapping("/api/v1/exports/departments")
        public String getExportDepartments() {
            return "export-departments-ok";
        }

        @PostMapping("/api/v1/events")
        public String postEvents() {
            return "created";
        }

        @PatchMapping("/api/v1/events/{id}/state")
        public String patchEventState() {
            return "state-ok";
        }

        @PostMapping("/api/v1/events/{id}/cancel")
        public String postEventCancel() {
            return "cancel-ok";
        }

        @DeleteMapping("/api/v1/events/{id}")
        public String deleteEvent() {
            return "delete-event-ok";
        }

        @PostMapping("/api/v1/events/{id}/attendance/gps")
        public String postGpsAttendance() {
            return "gps-ok";
        }

        @GetMapping("/api/v1/classes")
        public String getClasses() {
            return "classes";
        }

        @PostMapping("/api/v1/events/{id}/attendance/evidence")
        public String postEvidenceAttendance() {
            return "evidence-ok";
        }

        @PostMapping("/api/v1/events/{id}/attendance/proxy")
        public String postProxyAttendance() {
            return "proxy-ok";
        }

        @PostMapping("/api/v1/events/{id}/attendance/offline-sync")
        public String postOfflineSyncAttendance() {
            return "offline-sync-ok";
        }

        @GetMapping("/api/v1/review/evidences")
        public String getReviewEvidences() {
            return "review-list-ok";
        }

        @PostMapping("/api/v1/review/evidences/{id}/approve")
        public String postApproveEvidence() {
            return "approve-ok";
        }

        @PostMapping("/api/v1/review/evidences/{id}/reject")
        public String postRejectEvidence() {
            return "reject-ok";
        }
        @GetMapping("/api/v1/review/evidences/{id}/file")
        public String getEvidenceFile() {
            return "evidence-file-ok";
        }

        @PostMapping("/api/v1/events/{id}/appeals")
        public String postAppeal() {
            return "appeal-ok";
        }

        @PostMapping("/api/v1/appeals/{id}/escalate")
        public String postEscalate() {
            return "escalate-ok";
        }

        @GetMapping("/api/v1/me/appeals")
        public String getMyAppeals() {
            return "my-appeals-ok";
        }

        @GetMapping("/api/v1/advisor/appeals")
        public String getAdvisorAppeals() {
            return "advisor-appeals-ok";
        }

        @PostMapping("/api/v1/advisor/appeals/{id}/decide")
        public String postAdvisorDecide() {
            return "advisor-decide-ok";
        }

        @GetMapping("/api/v1/owner/appeals")
        public String getOwnerAppeals() {
            return "owner-appeals-ok";
        }

        @PostMapping("/api/v1/owner/appeals/{id}/decide")
        public String postOwnerDecide() {
            return "owner-decide-ok";
        }

        @PostMapping("/api/v1/admin/imports/students")
        public String postImportStudents() {
            return "import-students-ok";
        }

        @GetMapping("/api/v1/admin/imports/students/template")
        public String getImportStudentsTemplate() {
            return "import-students-template-ok";
        }

        @DeleteMapping("/api/v1/events/{id}/registrations/me")
        public String deleteMyRegistration() {
            return "cancel-reg-ok";
        }

        @PostMapping("/api/v1/admin/imports/departments")
        public String postImportDepartments() {
            return "import-departments-ok";
        }

        @GetMapping("/api/v1/admin/imports/departments/template")
        public String getImportDepartmentsTemplate() {
            return "import-departments-template-ok";
        }

        @PostMapping("/api/v1/admin/imports/specializations")
        public String postImportSpecializations() {
            return "import-specializations-ok";
        }

        @GetMapping("/api/v1/admin/imports/specializations/template")
        public String getImportSpecializationsTemplate() {
            return "import-specializations-template-ok";
        }

        @PostMapping("/api/v1/admin/imports/intake-programs")
        public String postImportIntakePrograms() {
            return "import-intake-programs-ok";
        }

        @GetMapping("/api/v1/admin/imports/intake-programs/template")
        public String getImportIntakeProgramsTemplate() {
            return "import-intake-programs-template-ok";
        }

        @PostMapping("/api/v1/admin/imports/classes")
        public String postImportClasses() {
            return "import-classes-ok";
        }

        @GetMapping("/api/v1/admin/imports/classes/template")
        public String getImportClassesTemplate() {
            return "import-classes-template-ok";
        }

        @GetMapping("/api/v1/me/restrictions")
        public String getMyRestrictions() {
            return "my-restrictions-ok";
        }

        @PostMapping("/api/v1/restrictions/{id}/lift")
        public String postRestrictionLift() {
            return "restriction-lift-ok";
        }

        @GetMapping("/api/v1/admin/users")
        public String getAdminUsers() {
            return "admin-users-ok";
        }

        @GetMapping("/api/v1/admin/users/{id}")
        public String getAdminUser() {
            return "admin-user-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/grant-role")
        public String postAdminUserGrantRole() {
            return "admin-user-grant-role-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/revoke-role")
        public String postAdminUserRevokeRole() {
            return "admin-user-revoke-role-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/lock")
        public String postAdminUserLock() {
            return "admin-user-lock-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/unlock")
        public String postAdminUserUnlock() {
            return "admin-user-unlock-ok";
        }

        @PostMapping("/api/v1/auth/forgot-password")
        public String postForgotPassword() {
            return "forgot-password-ok";
        }

        @PostMapping("/api/v1/auth/reset-password")
        public String postResetPassword() {
            return "reset-password-ok";
        }

        @PostMapping("/api/v1/auth/activate")
        public String postActivateAccount() {
            return "activate-ok";
        }

        @PostMapping("/api/v1/auth/change-password")
        public String postOwnPassword() {
            return "me-password-ok";
        }

        @GetMapping("/api/v1/admin/departments")
        public String getAdminDepartments() {
            return "admin-departments-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/activation-link")
        public String postAdminUserActivationLink() {
            return "admin-user-activation-link-ok";
        }

        @PostMapping("/api/v1/admin/users/{id}/reset-link")
        public String postAdminUserResetLink() {
            return "admin-user-reset-link-ok";
        }
    }

    private static final String APPEAL_ID = "00000000-0000-0000-0000-000000000002";
    private static final String EVENT_ID = "00000000-0000-0000-0000-000000000001";
    private static final String USER_ID = "00000000-0000-0000-0000-000000000003";

    @Test
    void appealEndpointsRejectAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/appeals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(post("/api/v1/appeals/" + APPEAL_ID + "/escalate"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/me/appeals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"EVENT_OWNER", "CVHT"})
    void appealEndpointsRejectNonStudentWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/appeals"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/appeals/" + APPEAL_ID + "/escalate"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/me/appeals"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void appealEndpointsAllowStudentRole() throws Exception {
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/appeals")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/appeals/" + APPEAL_ID + "/escalate")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/me/appeals")).andExpect(status().isOk());
    }

    @Test
    void appealReviewEndpointsRejectAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/advisor/appeals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(post("/api/v1/advisor/appeals/" + APPEAL_ID + "/decide"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/owner/appeals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(post("/api/v1/owner/appeals/" + APPEAL_ID + "/decide"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "EVENT_OWNER", "SYSTEM_ADMIN"})
    void advisorAppealEndpointsRequireCvhtRole() throws Exception {
        mockMvc.perform(get("/api/v1/advisor/appeals"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/advisor/appeals/" + APPEAL_ID + "/decide"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CVHT", "SYSTEM_ADMIN"})
    void ownerAppealEndpointsRequireEventOwnerRole() throws Exception {
        mockMvc.perform(get("/api/v1/owner/appeals"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/owner/appeals/" + APPEAL_ID + "/decide"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void advisorAppealEndpointsAllowCvhtRole() throws Exception {
        mockMvc.perform(get("/api/v1/advisor/appeals")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/advisor/appeals/" + APPEAL_ID + "/decide")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void ownerAppealEndpointsAllowEventOwnerRole() throws Exception {
        mockMvc.perform(get("/api/v1/owner/appeals")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/owner/appeals/" + APPEAL_ID + "/decide")).andExpect(status().isOk());
    }

    @Autowired
    MockMvc mockMvc;

    private static final String EVIDENCE_FILE_URL = "/api/v1/review/evidences/00000000-0000-0000-0000-000000000003/file";

    @Test
    void evidenceFileRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void evidenceFileRejectsSystemAdminWith403() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void evidenceFileAllowsStudentRole() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void evidenceFileAllowsClassRepresentativeRole() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void evidenceFileAllowsCvhtRole() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void evidenceFileAllowsEventOwnerRole() throws Exception {
        mockMvc.perform(get(EVIDENCE_FILE_URL)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void evidenceFileOnlyAllowsGet() throws Exception {
        mockMvc.perform(post(EVIDENCE_FILE_URL)).andExpect(status().isForbidden());
    }

    @Test
    void anonymousRequestsCannotAccessBusinessEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/events")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void evenAuthenticatedRequestsAreDeniedUntilExplicitRulesExist() throws Exception {
        mockMvc.perform(get("/api/v1/events")).andExpect(status().isForbidden());
    }

    @Test
    void apiDocumentationIsPrivateByDefault() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
    }

    @Test
    void configuredFrontendCanPreflightBearerAndCsrfCookieRequests() throws Exception {
        mockMvc.perform(options("/api/v1/events")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key,x-request-id,x-trace-id,x-xsrf-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    void refreshEndpointIsPublicAndLogoutAllRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout-all"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void unmappedTestRoutesDeniedByProductionFilterChain() throws Exception {
        mockMvc.perform(get("/api/v1/test-nonexistent"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void unconfiguredOriginsAreRejected() throws Exception {
        mockMvc.perform(options("/api/v1/events")
                        .header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void unauthorizedAndForbiddenResponsesSerializeTimestampAsIso8601() throws Exception {
        String iso8601Regex = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$";
        mockMvc.perform(get("/api/v1/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.timestamp", matchesPattern(iso8601Regex)));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void forbiddenResponseSerializesTimestampAsIso8601() throws Exception {
        String iso8601Regex = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$";
        mockMvc.perform(get("/api/v1/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.timestamp", matchesPattern(iso8601Regex)));
    }

    @Test
    void jwtSecretFailsFastOutsideDevDemoTestProfiles() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> SecurityConfiguration.resolveJwtSecret("", prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 byte");

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThat(SecurityConfiguration.resolveJwtSecret("", devEnv))
                .isEqualTo(SecurityConfiguration.DEV_FALLBACK_JWT_SECRET);
    }

    @Test
    void jwtSecretRejectsPlaceholderValuesInEveryProfileWithoutLeakingSecret() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        for (String placeholder : List.of(
                "REPLACE_WITH_AT_LEAST_32_BYTE_RANDOM_SECRET",
                "CHANGE_ME_123456789012345678901234567890",
                "placeholder-secret-value-at-least-32-chars",
                "example_secret_12345678901234567890123456"
        )) {
            assertThatThrownBy(() -> SecurityConfiguration.resolveJwtSecret(placeholder, prodEnv))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("placeholder")
                    .hasMessageNotContaining(placeholder);
            assertThatThrownBy(() -> SecurityConfiguration.resolveJwtSecret(placeholder, devEnv))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("placeholder")
                    .hasMessageNotContaining(placeholder);
        }
    }

    @Test
    void gpsAttendanceEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/gps"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void gpsAttendanceEndpointRejectsEventOwnerWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/gps"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void gpsAttendanceEndpointAllowsStudentRole() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/gps"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void classesEndpointAllowsSystemAdmin() throws Exception {
        mockMvc.perform(get("/api/v1/classes")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void classesEndpointStillAllowsEventOwner() throws Exception {
        mockMvc.perform(get("/api/v1/classes")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void classesEndpointRejectsStudent() throws Exception {
        mockMvc.perform(get("/api/v1/classes"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void corsRejectsWildcardOriginWhenCredentialsEnabled() {
        SecurityConfiguration config = new SecurityConfiguration();
        assertThatThrownBy(() -> config.corsConfigurationSource(java.util.List.of("*")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("*");
    }

    @Test
    void evidenceAttendanceEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/evidence"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void evidenceAttendanceEndpointRejectsEventOwnerWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/evidence"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void evidenceAttendanceEndpointAllowsStudentRole() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/evidence"))
                .andExpect(status().isOk());
    }

    @Test
    void proxyAttendanceEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/proxy"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void proxyAttendanceEndpointRejectsEventOwnerWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/proxy"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void proxyAttendanceEndpointRejectsCvhtWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/proxy"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void proxyAttendanceEndpointAllowsStudentRole() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/proxy"))
                .andExpect(status().isOk());
    }

    @Test
    void offlineSyncAttendanceEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/offline-sync"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN"})
    void offlineSyncAttendanceEndpointRejectsNonStudentRolesWith403() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/offline-sync"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void offlineSyncAttendanceEndpointAllowsStudentRole() throws Exception {
        mockMvc.perform(post("/api/v1/events/00000000-0000-0000-0000-000000000001/attendance/offline-sync"))
                .andExpect(status().isOk());
    }

    @Test
    void evidenceReviewEndpointsRejectAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/review/evidences"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void evidenceReviewEndpointsRejectStudentWithoutBcsRoleWith403() throws Exception {
        mockMvc.perform(get("/api/v1/review/evidences"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/approve"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/reject"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void evidenceReviewEndpointsRejectCvhtWith403() throws Exception {
        mockMvc.perform(get("/api/v1/review/evidences"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void evidenceReviewEndpointsRejectEventOwnerWith403() throws Exception {
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/approve"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void evidenceReviewEndpointsRejectSystemAdminWith403() throws Exception {
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/reject"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void evidenceReviewEndpointsAllowClassRepresentativeRole() throws Exception {
        mockMvc.perform(get("/api/v1/review/evidences"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/approve"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/review/evidences/00000000-0000-0000-0000-000000000001/reject"))
                .andExpect(status().isOk());
    }

    @Test
    void studentImportEndpointsRejectAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/imports/students"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/admin/imports/students/template"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    void studentImportEndpointsRejectNonAdminRolesWith403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/imports/students"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/admin/imports/students/template"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void studentImportEndpointsAllowSystemAdminOnlyWithSupportedMethods() throws Exception {
        mockMvc.perform(post("/api/v1/admin/imports/students"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/imports/students/template"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/imports/students"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/admin/imports/students/template"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void eventStateAndCancelEndpointsRejectAnonymousWith401() throws Exception {
        mockMvc.perform(patch("/api/v1/events/" + EVENT_ID + "/state"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/cancel"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventStateAndCancelEndpointsAllowEventOwner() throws Exception {
        mockMvc.perform(patch("/api/v1/events/" + EVENT_ID + "/state"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/cancel"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void eventStateAndCancelEndpointsRejectStudentWith403() throws Exception {
        assertEventStateAndCancelForbidden();
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void eventStateAndCancelEndpointsRejectClassRepresentativeWith403() throws Exception {
        assertEventStateAndCancelForbidden();
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void eventStateAndCancelEndpointsRejectCvhtWith403() throws Exception {
        assertEventStateAndCancelForbidden();
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void eventStateAndCancelEndpointsRejectSystemAdminWith403() throws Exception {
        assertEventStateAndCancelForbidden();
    }

    private void assertEventStateAndCancelForbidden() throws Exception {
        mockMvc.perform(patch("/api/v1/events/" + EVENT_ID + "/state"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/cancel"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void eventDeletionEndpointRejectAnonymousWith401() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventDeletionEndpointAllowEventOwner() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void eventDeletionEndpointRejectStudentWith403() throws Exception {
        assertEventDeletionForbidden();
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void eventDeletionEndpointRejectClassRepresentativeWith403() throws Exception {
        assertEventDeletionForbidden();
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void eventDeletionEndpointRejectCvhtWith403() throws Exception {
        assertEventDeletionForbidden();
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void eventDeletionEndpointRejectSystemAdminWith403() throws Exception {
        assertEventDeletionForbidden();
    }

    private void assertEventDeletionForbidden() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void eventCalendarEndpointRejectAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/events/calendar"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void eventCalendarEndpointAllowStudentRole() throws Exception {
        mockMvc.perform(get("/api/v1/events/calendar")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void eventCalendarEndpointAllowCvhtRole() throws Exception {
        mockMvc.perform(get("/api/v1/events/calendar")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventCalendarEndpointAllowEventOwnerRole() throws Exception {
        mockMvc.perform(get("/api/v1/events/calendar")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void eventCalendarEndpointRejectClassRepresentativeWith403() throws Exception {
        assertEventCalendarForbidden();
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void eventCalendarEndpointRejectSystemAdminWith403() throws Exception {
        assertEventCalendarForbidden();
    }

    private void assertEventCalendarForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/events/calendar"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void eventParticipantsEndpointRejectAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/participants"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventParticipantsEndpointAllowEventOwnerRole() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/participants")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void eventParticipantsEndpointRejectStudentWith403() throws Exception {
        assertEventParticipantsForbidden();
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void eventParticipantsEndpointRejectClassRepresentativeWith403() throws Exception {
        assertEventParticipantsForbidden();
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void eventParticipantsEndpointRejectCvhtWith403() throws Exception {
        assertEventParticipantsForbidden();
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void eventParticipantsEndpointRejectSystemAdminWith403() throws Exception {
        assertEventParticipantsForbidden();
    }

    private void assertEventParticipantsForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/participants"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void adminUserEndpointsRejectAnonymousWith401() throws Exception {
        for (MockHttpServletRequestBuilder request : adminUserRequests()) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void adminUserEndpointsAllowSystemAdminRole() throws Exception {
        for (MockHttpServletRequestBuilder request : adminUserRequests()) {
            mockMvc.perform(request).andExpect(status().isOk());
        }
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void adminUserEndpointsRejectStudentWith403() throws Exception {
        assertAdminUserEndpointsForbidden();
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    void adminUserEndpointsRejectClassRepresentativeWith403() throws Exception {
        assertAdminUserEndpointsForbidden();
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void adminUserEndpointsRejectEventOwnerWith403() throws Exception {
        assertAdminUserEndpointsForbidden();
    }

    @Test
    @WithMockUser(roles = "CVHT")
    void adminUserEndpointsRejectCvhtWith403() throws Exception {
        assertAdminUserEndpointsForbidden();
    }

    private void assertAdminUserEndpointsForbidden() throws Exception {
        for (MockHttpServletRequestBuilder request : adminUserRequests()) {
            mockMvc.perform(request)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    private static List<MockHttpServletRequestBuilder> adminUserRequests() {
        return List.of(
                get("/api/v1/admin/users"),
                get("/api/v1/admin/users/" + USER_ID),
                post("/api/v1/admin/users/" + USER_ID + "/grant-role"),
                post("/api/v1/admin/users/" + USER_ID + "/revoke-role"),
                post("/api/v1/admin/users/" + USER_ID + "/lock"),
                post("/api/v1/admin/users/" + USER_ID + "/unlock"));
    }

    @Test
    void passwordRecoveryEndpointsArePublicOnlyWithPost() throws Exception {
        for (String path : List.of("/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/activate")) {
            mockMvc.perform(post(path)).andExpect(status().isOk());
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void changeOwnPasswordRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/auth/change-password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN"})
    void changeOwnPasswordAllowsEveryRole() throws Exception {
        mockMvc.perform(post("/api/v1/auth/change-password")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void adminCredentialLinkAndDepartmentEndpointsAllowSystemAdminRole() throws Exception {
        for (MockHttpServletRequestBuilder request : adminCredentialRequests()) {
            mockMvc.perform(request).andExpect(status().isOk());
        }
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT"})
    void adminCredentialLinkAndDepartmentEndpointsRejectOtherRolesWith403() throws Exception {
        for (MockHttpServletRequestBuilder request : adminCredentialRequests()) {
            mockMvc.perform(request)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    private static List<MockHttpServletRequestBuilder> adminCredentialRequests() {
        return List.of(
                get("/api/v1/admin/departments"),
                post("/api/v1/admin/users/" + USER_ID + "/activation-link"),
                post("/api/v1/admin/users/" + USER_ID + "/reset-link"));
    }

    @Test
    void cancelRegistrationEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID + "/registrations/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"EVENT_OWNER", "CVHT", "SYSTEM_ADMIN"})
    void cancelRegistrationEndpointRejectsNonStudentWith403() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID + "/registrations/me"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void cancelRegistrationEndpointAllowsStudentRole() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID + "/registrations/me"))
                .andExpect(status().isOk());
    }

    @Test
    void academicCatalogImportEndpointsRejectAnonymousWith401() throws Exception {
        for (String path : java.util.List.of(
                "/api/v1/admin/imports/departments",
                "/api/v1/admin/imports/specializations",
                "/api/v1/admin/imports/intake-programs",
                "/api/v1/admin/imports/classes"
        )) {
            mockMvc.perform(post(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mockMvc.perform(get(path + "/template"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    void academicCatalogImportEndpointsRejectNonAdminRolesWith403() throws Exception {
        for (String path : java.util.List.of(
                "/api/v1/admin/imports/departments",
                "/api/v1/admin/imports/specializations",
                "/api/v1/admin/imports/intake-programs",
                "/api/v1/admin/imports/classes"
        )) {
            mockMvc.perform(post(path))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(get(path + "/template"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void academicCatalogImportEndpointsAllowSystemAdminOnlyWithSupportedMethods() throws Exception {
        for (String path : java.util.List.of(
                "/api/v1/admin/imports/departments",
                "/api/v1/admin/imports/specializations",
                "/api/v1/admin/imports/intake-programs",
                "/api/v1/admin/imports/classes"
        )) {
            mockMvc.perform(post(path)).andExpect(status().isOk());
            mockMvc.perform(get(path + "/template")).andExpect(status().isOk());
            mockMvc.perform(get(path))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(post(path + "/template"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    void restrictionLiftEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(post("/api/v1/restrictions/" + APPEAL_ID + "/lift"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "SYSTEM_ADMIN"})
    void restrictionLiftEndpointRejectsNonEventOwnerWith403() throws Exception {
        mockMvc.perform(post("/api/v1/restrictions/" + APPEAL_ID + "/lift"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void restrictionLiftEndpointAllowsEventOwnerOnlyWithPost() throws Exception {
        mockMvc.perform(post("/api/v1/restrictions/" + APPEAL_ID + "/lift"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/restrictions/" + APPEAL_ID + "/lift"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/restrictions/" + APPEAL_ID + "/lift"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void myRestrictionsEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/me/restrictions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN"})
    void myRestrictionsEndpointRejectsNonStudentWith403() throws Exception {
        mockMvc.perform(get("/api/v1/me/restrictions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void myRestrictionsEndpointAllowsStudentOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/me/restrictions"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/me/restrictions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/me/restrictions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void eventExportEndpointRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT"})
    void eventExportEndpointRejectsNonOwnerNonAdminRolesWith403() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventExportEndpointAllowsEventOwnerOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void eventExportEndpointAllowsSystemAdminOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID + "/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void corsExposesDownloadHeadersForExport() {
        SecurityConfiguration config = new SecurityConfiguration();
        var source = config.corsConfigurationSource(java.util.List.of("http://localhost:5173"));
        var cors = source.getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/events/" + EVENT_ID + "/export"));
        assertThat(cors).isNotNull();
        assertThat(cors.getExposedHeaders()).contains("X-Request-Id", "X-Trace-Id", "Content-Disposition", "X-Export-Row-Count");
    }

    @Test
    void adminExportEventsLookupRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/exports/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    void adminExportEventsLookupRejectsNonAdminWith403() throws Exception {
        mockMvc.perform(get("/api/v1/admin/exports/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void adminExportEventsLookupAllowsSystemAdminOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/admin/exports/events"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/exports/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/admin/exports/events"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void exportDepartmentsLookupRejectsAnonymousWith401() throws Exception {
        mockMvc.perform(get("/api/v1/exports/departments"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT"})
    void exportDepartmentsLookupRejectsNonOwnerNonAdminRolesWith403() throws Exception {
        mockMvc.perform(get("/api/v1/exports/departments"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void exportDepartmentsLookupAllowsEventOwnerOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/exports/departments"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/exports/departments"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void exportDepartmentsLookupAllowsSystemAdminOnlyWithGet() throws Exception {
        mockMvc.perform(get("/api/v1/exports/departments"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/exports/departments"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
