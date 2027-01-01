package vn.edu.qnu.events.evidence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EvidenceReviewIT {

    private static final String TEST_PASSWORD = "Demo@12345";

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private AttendanceEvidenceRepository evidenceRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private UUID adminId;
    private UUID ownerId;
    private UUID k49Class1Id;
    private UUID k49Class2Id;
    private UUID sv1Id;
    private UUID sv2Id;
    private UUID sv3Id;

    private AppUser bcsClass1A;
    private AppUser bcsClass1B;
    private AppUser bcsClass2;
    private AppUser bcsRevoked;

    private String bcs1AToken;
    private String bcs1BToken;
    private String bcs2Token;
    private String bcsRevokedToken;
    private String sv1Token;
    private String ownerToken;
    private String adminToken;

    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdAttendanceIds = new ArrayList<>();
    private final List<UUID> createdEvidenceIds = new ArrayList<>();
    private final List<UUID> createdAssignmentIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        k49Class2Id = orgClassRepository.findByCode("K49CNTT2").orElseThrow().getId();

        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        sv1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        sv2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        sv3Id = appUserRepository.findByLoginId("sv003").orElseThrow().getId();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        bcsClass1A = createBcsUser("bcs1a_" + suffix, "BCS Lớp 1A", k49Class1Id);
        bcsClass1B = createBcsUser("bcs1b_" + suffix, "BCS Lớp 1B", k49Class1Id);
        bcsClass2 = createBcsUser("bcs2_" + suffix, "BCS Lớp 2", k49Class2Id);
        bcsRevoked = createBcsUser("bcsrev_" + suffix, "BCS Đã Thu Hồi", k49Class1Id);

        assignBcsToClass(bcsClass1A.getId(), k49Class1Id, null);
        assignBcsToClass(bcsClass1B.getId(), k49Class1Id, null);
        assignBcsToClass(bcsClass2.getId(), k49Class2Id, null);
        assignBcsToClass(bcsRevoked.getId(), k49Class1Id, Instant.now().minus(1, ChronoUnit.HOURS));

        bcs1AToken = login(bcsClass1A.getLoginId());
        bcs1BToken = login(bcsClass1B.getLoginId());
        bcs2Token = login(bcsClass2.getLoginId());
        bcsRevokedToken = login(bcsRevoked.getLoginId());
        sv1Token = login("sv001");
        ownerToken = login("owner01");
        adminToken = login("admin01");
    }

    @AfterEach
    void tearDown() {
        for (UUID evidenceId : createdEvidenceIds) {
            jdbcTemplate.update("DELETE FROM attendance_evidences WHERE id = ?", evidenceId);
        }
        for (UUID attendanceId : createdAttendanceIds) {
            jdbcTemplate.update("DELETE FROM attendances WHERE id = ?", attendanceId);
        }
        for (UUID eventId : createdEventIds) {
            jdbcTemplate.update("DELETE FROM event_audience WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", eventId);
        }
        for (UUID assignmentId : createdAssignmentIds) {
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE id = ?", assignmentId);
        }
        for (UUID classId : createdClassIds) {
            jdbcTemplate.update("DELETE FROM org_class WHERE id = ?", classId);
        }
        for (UUID userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM auth_session WHERE user_id = ?", userId);
        }
        createdEvidenceIds.clear();
        createdAttendanceIds.clear();
        createdEventIds.clear();
        createdAssignmentIds.clear();
        createdClassIds.clear();
        createdUserIds.clear();
    }

    @Test
    @DisplayName("GET /api/v1/review/evidences chỉ trả hồ sơ thuộc lớp active của BCS và hỗ trợ lọc eventId/status")
    void listEvidencesFiltersByActiveBcsClassAssignmentAndQueryParams() throws Exception {
        Event eventA = createPublishedEvent("Sự kiện duyệt A");
        Event eventB = createPublishedEvent("Sự kiện duyệt B");

        AttendanceEvidence class1Pending = createEvidence(eventA.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");
        AttendanceEvidence class1Proxy = createEvidence(eventB.getId(), sv1Id, sv2Id, true, "PROXY_EVIDENCE", "PENDING");
        AttendanceEvidence class2Pending = createEvidence(eventA.getId(), sv3Id, sv3Id, false, "EVIDENCE", "PENDING");

        MvcResult result = mockMvc.perform(get("/api/v1/review/evidences")
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).get("content");
        List<String> returnedIds = new ArrayList<>();
        content.forEach(node -> {
            returnedIds.add(node.get("id").asText());
            assertThat(node.has("storageKey")).isFalse();
        });

        assertThat(returnedIds).contains(class1Pending.getId().toString(), class1Proxy.getId().toString());
        assertThat(returnedIds).doesNotContain(class2Pending.getId().toString());

        // Filter by eventId
        mockMvc.perform(get("/api/v1/review/evidences")
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .param("eventId", eventB.getId().toString())
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(class1Proxy.getId().toString()))
                .andExpect(jsonPath("$.content[0].isProxy").value(true))
                .andExpect(jsonPath("$.content[0].submittedByStudentCode").value("4901040002"));

        // Revoked BCS sees empty queue
        mockMvc.perform(get("/api/v1/review/evidences")
                        .header("Authorization", "Bearer " + bcsRevokedToken)
                        .param("eventId", eventA.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("POST approve duyệt hồ sơ hợp lệ sang ACCEPTED và ghi audit before/after")
    void approveTransitionsPendingToAcceptedWithAuditBeforeAfter() throws Exception {
        Event event = createPublishedEvent("Sự kiện Approve IT");
        AttendanceEvidence evidence = createEvidence(event.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Ảnh rõ nét, đúng địa điểm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(evidence.getId().toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.reviewedById").value(bcsClass1A.getId().toString()))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty())
                .andExpect(jsonPath("$.rejectionReason").value(nullValue()));

        Attendance updatedAttendance = attendanceRepository.findById(evidence.getAttendanceId()).orElseThrow();
        assertThat(updatedAttendance.getStatus()).isEqualTo("ACCEPTED");

        AttendanceEvidence updatedEvidence = evidenceRepository.findById(evidence.getId()).orElseThrow();
        assertThat(updatedEvidence.getReviewedBy()).isEqualTo(bcsClass1A.getId());
        assertThat(updatedEvidence.getReviewedAt()).isNotNull();
        assertThat(updatedEvidence.getRejectionReason()).isNull();

        List<AuditLog> audits = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "ATTENDANCE_EVIDENCE",
                evidence.getId().toString()
        );
        assertThat(audits).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("EVIDENCE_APPROVE");
            assertThat(log.getOutcome()).isEqualTo("SUCCESS");
            assertThat(log.getActorId()).isEqualTo(bcsClass1A.getId());
            assertThat(log.getDetails()).containsKeys("before", "after");
        });
    }

    @Test
    void classRepresentativeCannotApproveOwnEvidenceButAnotherReviewerCan() throws Exception {
        UUID reviewerId = bcsClass1A.getId();
        Event event = createPublishedEvent("Self-review policy");
        AttendanceEvidence evidence = createEvidence(
                event.getId(), reviewerId, reviewerId, false, "EVIDENCE", "PENDING");

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(attendanceRepository.findById(evidence.getAttendanceId()).orElseThrow().getStatus())
                .isEqualTo("PENDING");
        AttendanceEvidence pendingEvidence = evidenceRepository.findById(evidence.getId()).orElseThrow();
        assertThat(pendingEvidence.getReviewedBy()).isNull();
        assertThat(pendingEvidence.getReviewedAt()).isNull();
        assertThat(auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "ATTENDANCE_EVIDENCE", evidence.getId().toString()))
                .singleElement()
                .satisfies(log -> {
                    assertThat(log.getActorId()).isEqualTo(reviewerId);
                    assertThat(log.getAction()).isEqualTo("EVIDENCE_APPROVE");
                    assertThat(log.getOutcome()).isEqualTo("DENIED");
                    assertThat(log.getDetails()).containsEntry("denialReason", "SELF_REVIEW_NOT_ALLOWED")
                            .doesNotContainKey("storageKey");
                });

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1BToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.reviewedById").value(bcsClass1B.getId().toString()));
    }

    @Test
    @DisplayName("POST reject bắt buộc lý do 1-255 ký tự, lưu rejection_reason & reviewed_at (T0), ghi audit before/after")
    void rejectValidatesReasonAndPersistsRejectionWithAudit() throws Exception {
        Event event = createPublishedEvent("Sự kiện Reject IT");
        AttendanceEvidence evidence = createEvidence(event.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");

        // Blank reason -> 400
        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.reason").exists());

        // > 255 chars -> 400
        String tooLong = "a".repeat(256);
        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Valid reason -> 200
        String reason = "Ảnh mờ không nhìn rõ mặt sinh viên";
        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value(reason))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());

        Attendance updatedAttendance = attendanceRepository.findById(evidence.getAttendanceId()).orElseThrow();
        assertThat(updatedAttendance.getStatus()).isEqualTo("REJECTED");

        AttendanceEvidence updatedEvidence = evidenceRepository.findById(evidence.getId()).orElseThrow();
        assertThat(updatedEvidence.getRejectionReason()).isEqualTo(reason);
        assertThat(updatedEvidence.getReviewedAt()).isNotNull();

        List<AuditLog> audits = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "ATTENDANCE_EVIDENCE",
                evidence.getId().toString()
        );
        assertThat(audits).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("EVIDENCE_REJECT");
            assertThat(log.getOutcome()).isEqualTo("SUCCESS");
            assertThat(log.getDetails()).containsKeys("before", "after");
        });
    }

    @Test
    @DisplayName("[QE-151] BCS ngoài lớp hoặc đã bị thu hồi phân công nhận 403 FORBIDDEN và không thay đổi DB")
    void outOfClassOrRevokedBcsReceives403() throws Exception {
        Event event = createPublishedEvent("Sự kiện Scope 403 IT");
        AttendanceEvidence class1Evidence = createEvidence(event.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");

        // BCS class 2 tries to approve class 1 student -> 403
        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", class1Evidence.getId())
                        .header("Authorization", "Bearer " + bcs2Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Revoked BCS class 1 tries to reject -> 403
        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", class1Evidence.getId())
                        .header("Authorization", "Bearer " + bcsRevokedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Ngoài phạm vi\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Non-BCS roles -> 403
        mockMvc.perform(get("/api/v1/review/evidences").header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", class1Evidence.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", class1Evidence.getId())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // DB remains PENDING
        Attendance stillPending = attendanceRepository.findById(class1Evidence.getAttendanceId()).orElseThrow();
        assertThat(stillPending.getStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("Hồ sơ đã quyết định (ACCEPTED/REJECTED) không thể ghi đè (409 VERSION_CONFLICT)")
    void decidedEvidenceCannotBeOverwritten() throws Exception {
        Event event = createPublishedEvent("Sự kiện Immutable Decision IT");
        AttendanceEvidence evidence = createEvidence(event.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1AToken))
                .andExpect(status().isOk());

        // Second approve -> 409 VERSION_CONFLICT
        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1BToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        // Subsequent reject -> 409 VERSION_CONFLICT
        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidence.getId())
                        .header("Authorization", "Bearer " + bcs1BToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cố tình ghi đè\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        Attendance attendance = attendanceRepository.findById(evidence.getAttendanceId()).orElseThrow();
        assertThat(attendance.getStatus()).isEqualTo("ACCEPTED");
    }

    @Test
    @DisplayName("[QE-151] 2 BCS cùng lớp duyệt đồng thời 1 hồ sơ PENDING -> đúng 1 người thắng (200), 1 người nhận 409 VERSION_CONFLICT")
    void twoBcsReviewingConcurrentlyOnlyOneWinsWith409ForLoser() throws Exception {
        Event event = createPublishedEvent("Sự kiện Concurrent Review IT");
        AttendanceEvidence evidence = createEvidence(event.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Integer> bcsAApprove = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidence.getId())
                            .header("Authorization", "Bearer " + bcs1AToken))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };

        Callable<Integer> bcsBReject = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidence.getId())
                            .header("Authorization", "Bearer " + bcs1BToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Từ chối đồng thời\"}"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };

        try {
            Future<Integer> futureA = pool.submit(bcsAApprove);
            Future<Integer> futureB = pool.submit(bcsBReject);

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(
                    futureA.get(15, TimeUnit.SECONDS),
                    futureB.get(15, TimeUnit.SECONDS)
            );
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        Attendance finalAttendance = attendanceRepository.findById(evidence.getAttendanceId()).orElseThrow();
        AttendanceEvidence finalEvidence = evidenceRepository.findById(evidence.getId()).orElseThrow();
        assertThat(finalAttendance.getStatus()).isIn("ACCEPTED", "REJECTED");
        assertThat(finalEvidence.getReviewedBy()).isIn(bcsClass1A.getId(), bcsClass1B.getId());
        assertThat(finalEvidence.getReviewedAt()).isNotNull();
    }

    @Test
    @DisplayName("[QE-226] GET /api/v1/review/evidences/events hỗ trợ BCS thuần 0 lớp, loại lớp đã thu hồi, khử trùng và chặn rò chéo lớp")
    void reviewEventOptionsEnforcePureBcsScopeDistinctAndOrdering() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser pureBcsNoClass = appUserRepository.saveAndFlush(new AppUser(
                UUID.randomUUID(),
                "bcs_pure_" + suffix,
                passwordEncoder.encode(TEST_PASSWORD),
                "BCS Thuần Không Lớp",
                null,
                null,
                Set.of("CLASS_REPRESENTATIVE")
        ));
        createdUserIds.add(pureBcsNoClass.getId());
        String pureBcsNoClassToken = login(pureBcsNoClass.getLoginId());

        // BCS thuần 0 lớp -> 200 [] (không trả 403)
        mockMvc.perform(get("/api/v1/review/evidences/events")
                        .header("Authorization", "Bearer " + pureBcsNoClassToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));

        // Tạo 1 lớp rỗng và gán BCS thuần cho cả lớp rỗng lẫn K49CNTT1
        UUID emptyClassId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO org_class (id, code, name, faculty_name, cohort_year) VALUES (?, ?, ?, 'Khoa CNTT', 49)",
                emptyClassId,
                "QE226E" + suffix,
                "Lớp rỗng QE-226"
        );
        createdClassIds.add(emptyClassId);

        AppUser pureBcsTwoClasses = appUserRepository.saveAndFlush(new AppUser(
                UUID.randomUUID(),
                "bcs_two_" + suffix,
                passwordEncoder.encode(TEST_PASSWORD),
                "BCS Thuần Hai Lớp",
                null,
                null,
                Set.of("CLASS_REPRESENTATIVE")
        ));
        createdUserIds.add(pureBcsTwoClasses.getId());
        assignBcsToClass(pureBcsTwoClasses.getId(), emptyClassId, null);
        assignBcsToClass(pureBcsTwoClasses.getId(), k49Class1Id, null);
        String pureBcsTwoClassesToken = login(pureBcsTwoClasses.getLoginId());

        Instant base = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES);
        Event eventOlder = createPublishedEvent("Sự kiện cũ hơn", base.plus(1, ChronoUnit.HOURS));
        Event eventTieB = createPublishedEvent("Sự kiện B cùng giờ", base.plus(2, ChronoUnit.HOURS));
        Event eventTieA = createPublishedEvent("Sự kiện A cùng giờ", base.plus(2, ChronoUnit.HOURS));
        Event eventClass2Only = createPublishedEvent("Sự kiện chỉ lớp 2", base.plus(3, ChronoUnit.HOURS));

        // Nhiều minh chứng cùng lớp/cùng sự kiện -> chỉ trả 1 dòng distinct
        createEvidence(eventOlder.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");
        createEvidence(eventOlder.getId(), sv2Id, sv2Id, false, "EVIDENCE", "ACCEPTED");
        createEvidence(eventTieB.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");
        createEvidence(eventTieA.getId(), sv1Id, sv1Id, false, "EVIDENCE", "PENDING");
        // Sự kiện chỉ có minh chứng của lớp 2 -> tuyệt đối không lọt vào danh sách BCS lớp 1
        createEvidence(eventClass2Only.getId(), sv3Id, sv3Id, false, "EVIDENCE", "PENDING");

        MvcResult result = mockMvc.perform(get("/api/v1/review/evidences/events")
                        .header("Authorization", "Bearer " + pureBcsTwoClassesToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode options = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(options).hasSize(3);
        assertThat(options.get(0).get("id").asText()).isEqualTo(eventTieA.getId().toString());
        assertThat(options.get(0).get("title").asText()).isEqualTo("Sự kiện A cùng giờ");
        assertThat(options.get(1).get("id").asText()).isEqualTo(eventTieB.getId().toString());
        assertThat(options.get(1).get("title").asText()).isEqualTo("Sự kiện B cùng giờ");
        assertThat(options.get(2).get("id").asText()).isEqualTo(eventOlder.getId().toString());
        assertThat(options.get(2).get("title").asText()).isEqualTo("Sự kiện cũ hơn");

        // BCS đã thu hồi phân công -> 200 []
        mockMvc.perform(get("/api/v1/review/evidences/events")
                        .header("Authorization", "Bearer " + bcsRevokedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Các vai trò không phải CLASS_REPRESENTATIVE -> 403
        for (String nonBcsToken : List.of(sv1Token, ownerToken, adminToken)) {
            mockMvc.perform(get("/api/v1/review/evidences/events")
                            .header("Authorization", "Bearer " + nonBcsToken))
                    .andExpect(status().isForbidden());
        }
    }

    private AppUser createBcsUser(String loginId, String fullName, UUID classId) {
        AppUser user = new AppUser(
                UUID.randomUUID(),
                loginId,
                passwordEncoder.encode(TEST_PASSWORD),
                fullName,
                null,
                classId,
                Set.of("CLASS_REPRESENTATIVE", "STUDENT")
        );
        AppUser saved = appUserRepository.saveAndFlush(user);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private void assignBcsToClass(UUID bcsUserId, UUID classId, Instant revokedAt) {
        UUID assignmentId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                assignmentId,
                bcsUserId,
                classId,
                adminId,
                Timestamp.from(Instant.now().minus(2, ChronoUnit.HOURS)),
                revokedAt != null ? Timestamp.from(revokedAt) : null
        );
        createdAssignmentIds.add(assignmentId);
    }

    private Event createPublishedEvent(String title) {
        return createPublishedEvent(title, Instant.now().plus(1, ChronoUnit.HOURS));
    }

    private Event createPublishedEvent(String title, Instant startAt) {
        Instant now = Instant.now();
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả kiểm thử duyệt minh chứng QE-43",
                "Hội trường A",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(30, ChronoUnit.MINUTES),
                now.minus(15, ChronoUnit.MINUTES),
                startAt.plus(1, ChronoUnit.HOURS),
                AttendanceMethod.EVIDENCE,
                10,
                3,
                100,
                "Hội thảo khoa học",
                5,
                Set.of(k49Class1Id, k49Class2Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPreviewedVersion(0);
        event.setPublishedAt(now.minus(1, ChronoUnit.HOURS));
        event.setPublishedBy(ownerId);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private AttendanceEvidence createEvidence(
            UUID eventId,
            UUID studentId,
            UUID submittedBy,
            boolean isProxy,
            String method,
            String status
    ) {
        Instant now = Instant.now();
        Attendance attendance = new Attendance(UUID.randomUUID(), eventId, studentId, method, status, now);
        attendanceRepository.saveAndFlush(attendance);
        createdAttendanceIds.add(attendance.getId());

        AttendanceEvidence evidence = new AttendanceEvidence(
                UUID.randomUUID(),
                attendance.getId(),
                eventId,
                studentId,
                submittedBy,
                isProxy,
                "test/" + UUID.randomUUID() + ".jpg",
                "image/jpeg",
                20480,
                now
        );
        evidenceRepository.saveAndFlush(evidence);
        createdEvidenceIds.add(evidence.getId());
        return evidence;
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, TEST_PASSWORD))
                .accessToken();
    }
}
