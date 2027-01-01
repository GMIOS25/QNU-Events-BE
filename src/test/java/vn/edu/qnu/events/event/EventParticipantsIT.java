package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.support.TestUsers;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventParticipantsIT {

    private static final String PATH = "/api/v1/events/{id}/participants";
    private static final String AUTHORIZATION = "Authorization";
    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    // Sự kiện đặt xa trong tương lai để các job nền (no-show, lưu trữ) không chạm vào dữ liệu của test.
    private static final Instant START_AT = Instant.parse("2040-01-02T09:00:00Z");
    private static final Instant BASE_TIME = START_AT.minus(3, ChronoUnit.HOURS);
    private static final Map<String, Object> EMPTY_COUNTERS =
            Map.of("registered", 0, "waitingList", 0, "checkedIn", 0, "pendingEvidence", 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private String ownerToken;
    private UUID ownerId;
    private UUID otherOwnerId;
    private int studentSequence;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = login("owner01");
        ownerId = userId("owner01");
        otherOwnerId = userId("owner02");
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
        if (!createdUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds).update();
            for (UUID userId : createdUserIds) {
                jdbcClient.sql("DELETE FROM user_role WHERE user_id = :id").param("id", userId).update();
                jdbcClient.sql("DELETE FROM app_user WHERE id = :id").param("id", userId).update();
            }
        }
        for (UUID classId : createdClassIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id").param("id", classId).update();
        }
    }

    // A. Quyền truy cập

    @Test
    @DisplayName("QE-75: không có token thì trả 401 UNAUTHENTICATED")
    void withoutTokenReturns401() throws Exception {
        mockMvc.perform(get(PATH, UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("QE-75: STUDENT, CLASS_REPRESENTATIVE, CVHT, SYSTEM_ADMIN gọi danh sách người tham gia thì trả 403 FORBIDDEN")
    void otherRolesReceive403() throws Exception {
        UUID eventId = event(ownerId, EventStatus.PUBLISHED).getId();

        for (String role : List.of("STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "SYSTEM_ADMIN")) {
            UUID userId = newUser(role);
            mockMvc.perform(list(eventId).header(AUTHORIZATION, "Bearer " + tokenFor(userId, role)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("QE-75: sự kiện do chủ sự kiện khác tạo hoặc không tồn tại thì trả 404 NOT_FOUND")
    void eventOutsideOwnershipReturns404() throws Exception {
        UUID foreignEventId = event(otherOwnerId, EventStatus.PUBLISHED).getId();

        mockMvc.perform(list(foreignEventId).header(AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mockMvc.perform(list(UUID.randomUUID()).header(AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-75: sự kiện nháp và sự kiện đã hủy của chính mình vẫn tra được danh sách")
    void servesOwnDraftAndCancelledEvents() throws Exception {
        Event draft = event(ownerId, EventStatus.DRAFT);
        Event cancelled = cancelledEvent();
        register(cancelled.getId(), student("Nguyễn Văn An"), RegistrationStatus.REGISTERED, at(1), null);
        register(cancelled.getId(), student("Trần Thị Bình"), RegistrationStatus.REGISTERED, at(2), null);

        Map<String, Object> draftPage = page(list(draft.getId()));
        Map<String, Object> cancelledPage = page(list(cancelled.getId()));

        assertThat(content(draftPage)).isEmpty();
        assertThat(draftPage).containsEntry("totalElements", 0).containsEntry("counters", EMPTY_COUNTERS);
        assertThat(codes(cancelledPage)).containsExactly("QE752", "QE751");
        assertThat(cancelledPage.get("counters")).isEqualTo(Map.of("registered", 2, "waitingList", 0,
                "checkedIn", 0, "pendingEvidence", 0));
    }

    // B. Nội dung danh sách

    @Test
    @DisplayName("QE-75: mặc định chỉ trả sinh viên đang giữ suất (REGISTERED, WAITING_LIST), đăng ký mới nhất xếp trước")
    void listsOnlyStudentsHoldingASeatByDefault() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        register(event.getId(), student("Nguyễn Văn An"), RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), student("Trần Thị Bình"), RegistrationStatus.WAITING_LIST, at(2), 5L);
        register(event.getId(), student("Lê Hoàng Chi"), RegistrationStatus.CANCELLED, at(3), null);
        register(event.getId(), student("Phạm Minh Dũng"), RegistrationStatus.NO_SHOW, at(4), null);

        Map<String, Object> page = page(list(event.getId()));

        assertThat(codes(page)).containsExactly("QE752", "QE751");
        assertThat(page).containsEntry("totalElements", 2).containsEntry("totalPages", 1)
                .containsEntry("size", 20).containsEntry("number", 0);
    }

    @Test
    @DisplayName("QE-75: mỗi sinh viên một dòng theo lần đăng ký mới nhất (hủy rồi đăng ký lại chỉ tính lần sau)")
    void returnsOneRowPerStudentUsingLatestRegistration() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID reRegistered = student("Nguyễn Văn An");
        UUID cancelledLater = student("Trần Thị Bình");
        register(event.getId(), reRegistered, RegistrationStatus.CANCELLED, at(1), null);
        register(event.getId(), reRegistered, RegistrationStatus.REGISTERED, at(2), null);
        register(event.getId(), cancelledLater, RegistrationStatus.REGISTERED, at(3), null);
        register(event.getId(), cancelledLater, RegistrationStatus.CANCELLED, at(4), null);

        Map<String, Object> defaultPage = page(list(event.getId()));
        Map<String, Object> cancelledPage = page(list(event.getId()).param("status", "CANCELLED"));

        assertThat(codes(defaultPage)).containsExactly("QE751");
        assertThat(defaultPage.get("counters")).isEqualTo(Map.of("registered", 1, "waitingList", 0,
                "checkedIn", 0, "pendingEvidence", 0));
        assertThat(codes(cancelledPage)).containsExactly("QE752");
        assertThat(cancelledPage.get("counters")).isEqualTo(defaultPage.get("counters"));
    }

    @Test
    @DisplayName("QE-75: dòng danh sách có đúng các trường đã chốt (MSSV, họ tên, lớp, trạng thái) và không có email")
    void exposesAgreedFieldsWithoutEmail() throws Exception {
        UUID classId = newClass();
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID an = student("Nguyễn Văn An", classId, "qe75-" + UUID.randomUUID() + "@qnu.edu.vn");
        register(event.getId(), an, RegistrationStatus.REGISTERED, at(1), null);
        attendance(event.getId(), an, "DYNAMIC_QR", "ACCEPTED", at(5));

        Map<String, Object> row = content(page(list(event.getId()))).get(0);

        assertThat(row.keySet()).containsExactlyInAnyOrder("studentId", "studentCode", "fullName", "className",
                "status", "attendanceStatus", "attendanceMethod", "attendanceAt", "registeredAt");
        assertThat(row).containsEntry("studentId", an.toString())
                .containsEntry("studentCode", "QE751")
                .containsEntry("fullName", "Nguyễn Văn An")
                .containsEntry("className", "Lớp QE-75")
                .containsEntry("status", "REGISTERED")
                .containsEntry("attendanceStatus", "ACCEPTED")
                .containsEntry("attendanceMethod", "DYNAMIC_QR");
        assertThat(instant(row, "attendanceAt")).isEqualTo(at(5));
        assertThat(instant(row, "registeredAt")).isEqualTo(at(1));
    }

    @Test
    @DisplayName("QE-75: trạng thái điểm danh của từng dòng là ACCEPTED, PENDING, REJECTED hoặc NOT_CHECKED_IN")
    void reportsAttendanceStatusPerRow() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID accepted = student("Nguyễn Văn An");
        UUID pending = student("Trần Thị Bình");
        UUID rejected = student("Lê Hoàng Chi");
        UUID notCheckedIn = student("Phạm Minh Dũng");
        for (UUID studentId : List.of(accepted, pending, rejected, notCheckedIn)) {
            register(event.getId(), studentId, RegistrationStatus.REGISTERED, at(1), null);
        }
        attendance(event.getId(), accepted, "DYNAMIC_QR", "ACCEPTED", at(5));
        attendance(event.getId(), pending, "EVIDENCE", "PENDING", at(6));
        attendance(event.getId(), rejected, "EVIDENCE", "REJECTED", at(7));
        attendance(event.getId(), rejected, "EVIDENCE", "REJECTED", at(8));

        Map<String, Object> page = page(list(event.getId()));
        Map<String, Map<String, Object>> rowsByCode = indexByCode(page);

        assertThat(rowsByCode.get("QE751")).containsEntry("attendanceStatus", "ACCEPTED")
                .containsEntry("attendanceMethod", "DYNAMIC_QR");
        assertThat(rowsByCode.get("QE752")).containsEntry("attendanceStatus", "PENDING")
                .containsEntry("attendanceMethod", "EVIDENCE");
        assertThat(rowsByCode.get("QE753")).containsEntry("attendanceStatus", "REJECTED");
        assertThat(instant(rowsByCode.get("QE753"), "attendanceAt")).isEqualTo(at(8));
        assertThat(rowsByCode.get("QE754")).containsEntry("attendanceStatus", "NOT_CHECKED_IN")
                .doesNotContainKeys("attendanceMethod", "attendanceAt");
        assertThat(page.get("counters")).isEqualTo(Map.of("registered", 4, "waitingList", 0,
                "checkedIn", 1, "pendingEvidence", 1));
    }

    @Test
    @DisplayName("QE-75: minh chứng đang chờ bị QR hợp lệ ghi đè thì dòng hiển thị ACCEPTED, không hiển thị REJECTED")
    void acceptedAttendanceWinsOverSupersededPendingEvidence() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID an = student("Nguyễn Văn An");
        register(event.getId(), an, RegistrationStatus.REGISTERED, at(1), null);
        attendance(event.getId(), an, "EVIDENCE", "REJECTED", at(5));
        attendance(event.getId(), an, "DYNAMIC_QR", "ACCEPTED", at(6));

        Map<String, Object> row = content(page(list(event.getId()))).get(0);

        assertThat(row).containsEntry("attendanceStatus", "ACCEPTED").containsEntry("attendanceMethod", "DYNAMIC_QR");
        assertThat(instant(row, "attendanceAt")).isEqualTo(at(6));
    }

    @Test
    @DisplayName("QE-75: dòng danh sách chờ có waitOrder, dòng đã có suất không có waitOrder")
    void waitingListRowCarriesWaitOrder() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        register(event.getId(), student("Nguyễn Văn An"), RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), student("Trần Thị Bình"), RegistrationStatus.WAITING_LIST, at(2), 7L);

        Map<String, Map<String, Object>> rowsByCode = indexByCode(page(list(event.getId())));

        assertThat(rowsByCode.get("QE752")).containsEntry("status", "WAITING_LIST").containsEntry("waitOrder", 7);
        assertThat(rowsByCode.get("QE751")).containsEntry("status", "REGISTERED").doesNotContainKey("waitOrder");
    }

    // C. Bộ lọc và tìm kiếm

    @Test
    @DisplayName("QE-75: status lọc theo trạng thái đăng ký REGISTERED, WAITING_LIST, CANCELLED, NO_SHOW")
    void filtersByRegistrationStatus() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        register(event.getId(), student("Nguyễn Văn An"), RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), student("Trần Thị Bình"), RegistrationStatus.WAITING_LIST, at(2), 3L);
        register(event.getId(), student("Lê Hoàng Chi"), RegistrationStatus.CANCELLED, at(3), null);
        register(event.getId(), student("Phạm Minh Dũng"), RegistrationStatus.NO_SHOW, at(4), null);

        assertThat(codes(page(list(event.getId()).param("status", "REGISTERED")))).containsExactly("QE751");
        assertThat(codes(page(list(event.getId()).param("status", "WAITING_LIST")))).containsExactly("QE752");
        assertThat(codes(page(list(event.getId()).param("status", "CANCELLED")))).containsExactly("QE753");
        Map<String, Object> noShowPage = page(list(event.getId()).param("status", "NO_SHOW"));

        assertThat(codes(noShowPage)).containsExactly("QE754");
        assertThat(noShowPage).containsEntry("totalElements", 1);
    }

    @Test
    @DisplayName("QE-75: attendance lọc theo trạng thái điểm danh và kết hợp được với status")
    void filtersByAttendanceStatus() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID accepted = student("Nguyễn Văn An");
        UUID pending = student("Trần Thị Bình");
        UUID rejected = student("Lê Hoàng Chi");
        UUID notCheckedIn = student("Phạm Minh Dũng");
        UUID waiting = student("Phạm Minh Em");
        for (UUID studentId : List.of(accepted, pending, rejected, notCheckedIn)) {
            register(event.getId(), studentId, RegistrationStatus.REGISTERED, at(1), null);
        }
        register(event.getId(), waiting, RegistrationStatus.WAITING_LIST, at(2), 2L);
        attendance(event.getId(), accepted, "DYNAMIC_QR", "ACCEPTED", at(5));
        attendance(event.getId(), pending, "EVIDENCE", "PENDING", at(6));
        attendance(event.getId(), rejected, "EVIDENCE", "REJECTED", at(7));

        assertThat(codes(page(list(event.getId()).param("attendance", "ACCEPTED")))).containsExactly("QE751");
        assertThat(codes(page(list(event.getId()).param("attendance", "PENDING")))).containsExactly("QE752");
        assertThat(codes(page(list(event.getId()).param("attendance", "REJECTED")))).containsExactly("QE753");
        assertThat(codes(page(list(event.getId()).param("attendance", "NOT_CHECKED_IN"))))
                .containsExactly("QE755", "QE754");
        assertThat(codes(page(list(event.getId()).param("attendance", "NOT_CHECKED_IN").param("status", "REGISTERED"))))
                .containsExactly("QE754");
        assertThat(content(page(list(event.getId()).param("attendance", "ACCEPTED").param("status", "WAITING_LIST"))))
                .isEmpty();
    }

    @Test
    @DisplayName("QE-75: status hoặc attendance nhận giá trị ngoài danh mục thì trả 400 VALIDATION_FAILED")
    void invalidFilterValuesReturn400() throws Exception {
        UUID eventId = event(ownerId, EventStatus.PUBLISHED).getId();

        assertBadRequest(list(eventId).param("status", "ACCEPTED"));
        assertBadRequest(list(eventId).param("status", "registered,waiting"));
        assertBadRequest(list(eventId).param("attendance", "REGISTERED"));
        assertBadRequest(list(eventId).param("attendance", "pending"));
    }

    @Test
    @DisplayName("QE-75: q khớp tiền tố MSSV hoặc đoạn chứa trong họ tên, không phân biệt hoa thường; % và _ là ký tự thường")
    void searchesByStudentCodePrefixAndName() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        register(event.getId(), student("Nguyễn Văn An"), RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), student("Trần Thị Bình"), RegistrationStatus.REGISTERED, at(2), null);
        register(event.getId(), student("Nguyễn Văn Cường"), RegistrationStatus.REGISTERED, at(3), null);

        assertThat(codes(page(list(event.getId()).param("q", "qe753")))).containsExactly("QE753");
        assertThat(codes(page(list(event.getId()).param("q", "  "))).size()).isEqualTo(3);
        assertThat(codes(page(list(event.getId()).param("q", "NGUYỄN VĂN")))).containsExactly("QE753", "QE751");
        assertThat(codes(page(list(event.getId()).param("q", "thị")))).containsExactly("QE752");
        assertThat(content(page(list(event.getId()).param("q", "%")))).isEmpty();
        assertThat(content(page(list(event.getId()).param("q", "QE75_")))).isEmpty();
    }

    // D. Phân trang

    @Test
    @DisplayName("QE-75: mặc định mỗi trang 20 dòng, trang sau không trùng dòng trang trước")
    void paginatesAtTwentyRowsPerPage() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        for (int i = 1; i <= 25; i++) {
            register(event.getId(), student("Sinh viên " + i), RegistrationStatus.REGISTERED, at(i), null);
        }

        Map<String, Object> firstPage = page(list(event.getId()));
        Map<String, Object> secondPage = page(list(event.getId()).param("page", "1"));

        assertThat(firstPage).containsEntry("totalElements", 25).containsEntry("totalPages", 2)
                .containsEntry("size", 20).containsEntry("number", 0);
        assertThat(content(firstPage)).hasSize(20);
        assertThat(secondPage).containsEntry("number", 1);
        assertThat(content(secondPage)).hasSize(5);
        assertThat(codes(firstPage)).startsWith("QE7525").doesNotContainAnyElementsOf(codes(secondPage));
        assertThat(codes(secondPage)).containsExactly("QE755", "QE754", "QE753", "QE752", "QE751");
    }

    @Test
    @DisplayName("QE-75: size lớn hơn 100 bị giới hạn về 100")
    void capsPageSizeAtHundred() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        for (int i = 1; i <= 3; i++) {
            register(event.getId(), student("Sinh viên " + i), RegistrationStatus.REGISTERED, at(i), null);
        }

        Map<String, Object> page = page(list(event.getId()).param("size", "500"));

        assertThat(page).containsEntry("size", 100).containsEntry("totalElements", 3);
        assertThat(content(page)).hasSize(3);
    }

    // E. Bộ đếm

    @Test
    @DisplayName("QE-75: bộ đếm tính trên toàn sự kiện, không đổi theo bộ lọc")
    void countersCoverWholeEventRegardlessOfFilter() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID accepted = student("Nguyễn Văn An");
        UUID waiting = student("Trần Thị Bình");
        UUID pending = student("Lê Hoàng Chi");
        UUID rejected = student("Phạm Minh Dũng");
        register(event.getId(), accepted, RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), waiting, RegistrationStatus.WAITING_LIST, at(2), 1L);
        register(event.getId(), pending, RegistrationStatus.REGISTERED, at(3), null);
        register(event.getId(), rejected, RegistrationStatus.REGISTERED, at(4), null);
        register(event.getId(), student("Phạm Minh Em"), RegistrationStatus.CANCELLED, at(5), null);
        register(event.getId(), student("Hoàng Kim Phong"), RegistrationStatus.NO_SHOW, at(6), null);
        attendance(event.getId(), accepted, "DYNAMIC_QR", "ACCEPTED", at(7));
        attendance(event.getId(), pending, "EVIDENCE", "PENDING", at(8));
        attendance(event.getId(), rejected, "EVIDENCE", "REJECTED", at(9));
        Map<String, Object> expectedCounters = Map.of("registered", 3, "waitingList", 1, "checkedIn", 1,
                "pendingEvidence", 1);

        Map<String, Object> defaultPage = page(list(event.getId()));
        Map<String, Object> waitingPage = page(list(event.getId()).param("status", "WAITING_LIST"));

        assertThat(defaultPage.get("counters")).isEqualTo(expectedCounters);
        assertThat(codes(waitingPage)).containsExactly("QE752");
        assertThat(waitingPage.get("counters")).isEqualTo(expectedCounters);
    }

    @Test
    @DisplayName("QE-75: bộ đếm phản ánh ngay lần điểm danh mới ở lần gọi kế tiếp")
    void countersFollowNewCheckIns() throws Exception {
        Event event = event(ownerId, EventStatus.PUBLISHED);
        UUID an = student("Nguyễn Văn An");
        UUID binh = student("Trần Thị Bình");
        register(event.getId(), an, RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), binh, RegistrationStatus.REGISTERED, at(2), null);

        assertThat(page(list(event.getId())).get("counters"))
                .isEqualTo(Map.of("registered", 2, "waitingList", 0, "checkedIn", 0, "pendingEvidence", 0));
        attendance(event.getId(), an, "DYNAMIC_QR", "ACCEPTED", at(5));

        assertThat(page(list(event.getId())).get("counters"))
                .isEqualTo(Map.of("registered", 2, "waitingList", 0, "checkedIn", 1, "pendingEvidence", 0));
        attendance(event.getId(), binh, "GPS", "ACCEPTED", at(6));

        assertThat(page(list(event.getId())).get("counters"))
                .isEqualTo(Map.of("registered", 2, "waitingList", 0, "checkedIn", 2, "pendingEvidence", 0));
        assertThat(codes(page(list(event.getId()).param("attendance", "ACCEPTED")))).containsExactly("QE752", "QE751");
    }

    @Test
    @DisplayName("QE-226: trả cờ cảnh báo GPS cho EVENT_OWNER và ẩn tuyệt đối khỏi endpoint sinh viên (A-QE55-03)")
    void exposesGpsSuspiciousFieldsToOwnerOnlyAndOmitsFromStudentEndpoints() throws Exception {
        Event event = EventLifecycleTestSupport.newEvent(ownerId, "QE-226 sự kiện GPS", EventStatus.PUBLISHED,
                START_AT.minus(2, ChronoUnit.HOURS), START_AT.minus(15, ChronoUnit.MINUTES), START_AT, Set.of(K49CNTT1));
        event.setAttendanceMethod(AttendanceMethod.GPS);
        event.setGpsLat(13.7589);
        event.setGpsLng(109.2183);
        event.setAllowedRadiusMeters(50);
        event = eventRepository.saveAndFlush(event);
        createdEventIds.add(event.getId());

        UUID suspiciousStudent = student("Sinh viên GPS đáng ngờ", K49CNTT1, null);
        UUID cleanGpsStudent = student("Sinh viên GPS bình thường", K49CNTT1, null);
        UUID pendingStudent = student("Sinh viên chưa điểm danh", K49CNTT1, null);
        register(event.getId(), suspiciousStudent, RegistrationStatus.REGISTERED, at(1), null);
        register(event.getId(), cleanGpsStudent, RegistrationStatus.REGISTERED, at(2), null);
        register(event.getId(), pendingStudent, RegistrationStatus.REGISTERED, at(3), null);

        gpsAttendance(event.getId(), suspiciousStudent, "GPS", "ACCEPTED", at(5),
                true, "LOW_GPS_ACCURACY", 12.5, 250.0);
        gpsAttendance(event.getId(), cleanGpsStudent, "GPS", "ACCEPTED", at(6),
                false, null, 8.2, 15.0);

        Map<String, Map<String, Object>> rowsByCode = indexByCode(page(list(event.getId())));

        assertThat(rowsByCode.get("QE751"))
                .containsEntry("suspiciousFlag", true)
                .containsEntry("suspiciousReason", "LOW_GPS_ACCURACY")
                .containsEntry("checkinDistanceMeters", 12.5)
                .containsEntry("gpsAccuracyMeters", 250.0);
        assertThat(rowsByCode.get("QE752"))
                .containsEntry("suspiciousFlag", false)
                .containsEntry("checkinDistanceMeters", 8.2)
                .containsEntry("gpsAccuracyMeters", 15.0)
                .doesNotContainKey("suspiciousReason");
        assertThat(rowsByCode.get("QE753"))
                .doesNotContainKeys("suspiciousFlag", "suspiciousReason",
                        "checkinDistanceMeters", "gpsAccuracyMeters");

        AuthSession studentSession = authSessionRepository.saveAndFlush(
                new AuthSession(null, suspiciousStudent, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        String studentToken = "Bearer " + jwtService.createToken(
                suspiciousStudent, studentSession.getId(), List.of("STUDENT"), K49CNTT1, studentSession.getExpiresAt());
        String myAttendanceJson = mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                        .header(AUTHORIZATION, studentToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String myHistoryJson = mockMvc.perform(get("/api/v1/me/history")
                        .header(AUTHORIZATION, studentToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        for (String leakedField : List.of("suspiciousFlag", "suspiciousReason",
                "checkinDistanceMeters", "gpsAccuracyMeters")) {
            assertThat(myAttendanceJson).doesNotContain(leakedField);
            assertThat(myHistoryJson).doesNotContain(leakedField);
        }
    }

    // Hỗ trợ

    // Đăng nhập tài khoản demo, mật khẩu lấy từ cấu hình seed để test không chứa literal mật khẩu.
    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, demoPassword)).accessToken();
    }

    // Tạo tài khoản và phiên trực tiếp (không đăng nhập) để không sinh audit_logs tham chiếu tài khoản, sau test xóa được.
    private UUID newUser(String... roles) {
        AppUser user = appUserRepository.saveAndFlush(new AppUser(UUID.randomUUID(),
                "qe75_" + UUID.randomUUID().toString().substring(0, 8), passwordHash(),
                "Người dùng test QE-75", null, null, new HashSet<>(Arrays.asList(roles))));
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private UUID student(String fullName) {
        return student(fullName, null, null);
    }

    private UUID student(String fullName, UUID classId, String email) {
        AppUser user = new AppUser(UUID.randomUUID(),
                "qe75sv_" + UUID.randomUUID().toString().substring(0, 8), passwordHash(),
                fullName, "QE75" + (++studentSequence), classId, new HashSet<>(Set.of("STUDENT")));
        user.setEmail(email);
        user = appUserRepository.saveAndFlush(user);
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private String passwordHash() {
        return jdbcClient.sql("SELECT password_hash FROM app_user WHERE login_id = 'owner01'")
                .query(String.class).single();
    }

    private String tokenFor(UUID userId, String... roles) {
        AuthSession session = authSessionRepository.saveAndFlush(
                new AuthSession(null, userId, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        return jwtService.createToken(userId, session.getId(), List.of(roles), null, session.getExpiresAt());
    }

    private UUID newClass() {
        UUID classId = TestUsers.createOrgClass(jdbcClient, "QE75C" + System.nanoTime(), "Lớp QE-75");
        createdClassIds.add(classId);
        return classId;
    }

    private Event event(UUID eventOwnerId, EventStatus status) {
        Event event = EventLifecycleTestSupport.newEvent(eventOwnerId, "QE-75 danh sách người tham gia", status,
                START_AT.minus(2, ChronoUnit.HOURS), START_AT.minus(15, ChronoUnit.MINUTES), START_AT, Set.of(K49CNTT1));
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Event cancelledEvent() {
        Event event = event(ownerId, EventStatus.CANCELLED);
        event.setCancelReason("Hết kinh phí tổ chức");
        event.setCancelledAt(Instant.now());
        return eventRepository.saveAndFlush(event);
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status, Instant registeredAt, Long waitOrder) {
        Registration registration = new Registration(UUID.randomUUID(), eventId, studentId, status, registeredAt,
                registeredAt);
        registration.setWaitOrder(waitOrder);
        if (status == RegistrationStatus.WAITING_LIST) {
            registration.setWaitingAt(registeredAt);
        }
        registrationRepository.saveAndFlush(registration);
    }

    private void attendance(UUID eventId, UUID studentId, String method, String status, Instant recordedAt) {
        jdbcClient.sql("""
                        INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
                        VALUES (:id, :eventId, :studentId, :method, :status, :recordedAt, :recordedAt)
                        """)
                .param("id", UUID.randomUUID())
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("status", status)
                .param("recordedAt", Timestamp.from(recordedAt))
                .update();
    }

    private void gpsAttendance(
            UUID eventId,
            UUID studentId,
            String method,
            String status,
            Instant recordedAt,
            boolean suspiciousFlag,
            String suspiciousReason,
            Double distanceMeters,
            Double accuracyMeters
    ) {
        jdbcClient.sql("""
                        INSERT INTO attendances (
                            id, event_id, student_id, method, status, recorded_at, created_at,
                            gps_lat, gps_lng, gps_accuracy, checkin_distance_meters, suspicious_flag, suspicious_reason
                        ) VALUES (
                            :id, :eventId, :studentId, :method, :status, :recordedAt, :recordedAt,
                            13.7589, 109.2183, :accuracy, :distance, :suspiciousFlag, :suspiciousReason
                        )
                        """)
                .param("id", UUID.randomUUID())
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("status", status)
                .param("recordedAt", Timestamp.from(recordedAt))
                .param("accuracy", accuracyMeters)
                .param("distance", distanceMeters)
                .param("suspiciousFlag", suspiciousFlag)
                .param("suspiciousReason", suspiciousReason)
                .update();
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private static Instant at(int minute) {
        return BASE_TIME.plus(minute, ChronoUnit.MINUTES);
    }

    private MockHttpServletRequestBuilder list(UUID eventId) {
        return get(PATH, eventId);
    }

    private Map<String, Object> page(MockHttpServletRequestBuilder request) throws Exception {
        String body = mockMvc.perform(request.header(AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$");
    }

    private void assertBadRequest(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request.header(AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> content(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("content");
    }

    private static List<String> codes(Map<String, Object> page) {
        return content(page).stream().map(row -> (String) row.get("studentCode")).toList();
    }

    private static Map<String, Map<String, Object>> indexByCode(Map<String, Object> page) {
        Map<String, Map<String, Object>> indexed = new HashMap<>();
        for (Map<String, Object> row : content(page)) {
            indexed.put((String) row.get("studentCode"), row);
        }
        return indexed;
    }

    private static Instant instant(Map<String, Object> row, String field) {
        return Instant.parse(String.valueOf(row.get(field)));
    }
}
