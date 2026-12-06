package vn.edu.qnu.events.student;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import com.jayway.jsonpath.JsonPath;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.emptyOrNullString;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class HistoryIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AttendanceRepository attendanceRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EvidenceStoragePort evidenceStoragePort;

    /** File minh chứng thật ghi vào storage trong test, xóa ở tearDown. */
    private final List<String> storedKeys = new ArrayList<>();

    private String student1Token;
    private String student2Token;
    private String student3Token;
    private String ownerToken;

    private UUID student1Id;
    private UUID student2Id;
    private UUID student3Id;
    private UUID ownerId;
    private UUID k49ClassId;

    @BeforeEach
    void setUp() {
        student1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        student2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        student3Token = authService.login(new LoginRequest("sv003", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();

        student1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        student2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        student3Id = appUserRepository.findByLoginId("sv003").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();

        k49ClassId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        // appeals / attendance_evidences tham chiếu attendances -> xóa trước
        jdbcTemplate.update("DELETE FROM appeals");
        jdbcTemplate.update("DELETE FROM attendance_evidences");
        attendanceRepository.deleteAll();
        registrationRepository.deleteAll();
        storedKeys.forEach(evidenceStoragePort::delete);
        storedKeys.clear();
    }

    private Event createEvent(String title, int points) {
        Instant now = Instant.now();
        Instant startAt = now.plus(2, ChronoUnit.DAYS);
        return createEventWithCustom(title, points, "Hội thảo khoa học", startAt);
    }

    private Event createEventWithCustom(String title, int points, String activityType, Instant startAt) {
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        Instant regDeadline = startAt.minus(2, ChronoUnit.HOURS);
        Instant attOpen = startAt.minus(15, ChronoUnit.MINUTES);
        Instant attClose = endAt.plus(15, ChronoUnit.MINUTES);

        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện",
                "Hội trường A",
                startAt,
                endAt,
                regDeadline,
                attOpen,
                attClose,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                100,
                activityType,
                points,
                Set.of(k49ClassId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(Instant.now());
        return eventRepository.saveAndFlush(event);
    }

    @Test
    @DisplayName("1. Chưa đăng nhập gọi GET /api/v1/me/history -> 401 UNAUTHENTICATED")
    void unauthenticatedCallFails() throws Exception {
        mockMvc.perform(get("/api/v1/me/history"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("2. Role EVENT_OWNER gọi GET /api/v1/me/history -> 403 FORBIDDEN")
    void ownerRoleCallFails() throws Exception {
        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("3. Sinh viên chưa đăng ký sự kiện nào -> 200 OK danh sách rỗng (content=[])")
    void studentWithoutRegistrationsReturnsEmptyList() throws Exception {
        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student3Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("4. Sinh viên đã đăng ký nhưng chưa điểm danh -> attendanceStatus: NOT_CHECKED_IN, attendanceAt: null")
    void registeredEventShowsNotCheckedIn() throws Exception {
        Event event = createEvent("Sự kiện chưa điểm danh", 10);
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), event.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện chưa điểm danh"))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("NOT_CHECKED_IN"))
                .andExpect(jsonPath("$.content[0].attendanceAt").doesNotExist())
                .andExpect(jsonPath("$.content[0].activityPoints").value(10))
                .andExpect(jsonPath("$.content[0].method").value("DYNAMIC_QR"));
    }

    @Test
    @DisplayName("5. Sinh viên đã đăng ký và đã điểm danh -> attendanceStatus: ACCEPTED, attendanceAt không null")
    void registeredAndAttendedEventShowsAccepted() throws Exception {
        Event event = createEvent("Sự kiện đã điểm danh", 15);
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), event.getId(), student2Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), event.getId(), student2Id, "DYNAMIC_QR", "ACCEPTED", Instant.now()
        ));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện đã điểm danh"))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].attendanceAt", not(emptyOrNullString())))
                .andExpect(jsonPath("$.content[0].activityPoints").value(15));
    }

    @Test
    @DisplayName("6. Phân lập dữ liệu: Sinh viên A không nhìn thấy lịch sử của sinh viên B")
    void studentDataIsolation() throws Exception {
        Event event = createEvent("Sự kiện chỉ sinh viên 2 tham gia", 20);
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), event.getId(), student2Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // Sinh viên 3 kiểm tra -> không có sự kiện này trong content
        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student3Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.eventId == '%s')]", event.getId().toString()).doesNotExist());
    }

    @Test
    @DisplayName("7. Phân trang: Hỗ trợ page, size, totalElements, totalPages")
    void paginationWorksCorrectly() throws Exception {
        Event e1 = createEvent("Sự kiện trang 1", 10);
        Event e2 = createEvent("Sự kiện trang 2", 15);

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), e1.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), e2.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // Lấy trang 0 với size 1
        mockMvc.perform(get("/api/v1/me/history?page=0&size=1")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(1));

        // Lấy trang 1 với size 1
        mockMvc.perform(get("/api/v1/me/history?page=1&size=1")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.number").value(1));
    }

    @Test
    @DisplayName("8. Bộ lọc: Lọc theo attendanceStatus (ACCEPTED và NOT_CHECKED_IN)")
    void filterByAttendanceStatus() throws Exception {
        Event attendedEvent = createEvent("Sự kiện ĐÃ điểm danh", 10);
        Event unattendedEvent = createEvent("Sự kiện CHƯA điểm danh", 10);

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), attendedEvent.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), attendedEvent.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", Instant.now()
        ));

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), unattendedEvent.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // Lọc chỉ sự kiện ACCEPTED
        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=ACCEPTED")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].eventId").value(attendedEvent.getId().toString()))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"));

        // Lọc chỉ sự kiện NOT_CHECKED_IN
        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=NOT_CHECKED_IN")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].eventId").value(unattendedEvent.getId().toString()))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("NOT_CHECKED_IN"));
    }

    @Test
    @DisplayName("9. Bộ lọc: Lọc theo activityType")
    void filterByActivityType() throws Exception {
        Event seminar = createEventWithCustom("Hội thảo AI", 10, "Hội thảo học thuật", Instant.now().plus(2, ChronoUnit.DAYS));
        Event volunteer = createEventWithCustom("Tiếp sức mùa thi", 15, "Hoạt động tình nguyện", Instant.now().plus(3, ChronoUnit.DAYS));

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), seminar.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), volunteer.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // Lọc theo "Hoạt động tình nguyện"
        mockMvc.perform(get("/api/v1/me/history?activityType=Hoạt động tình nguyện")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Tiếp sức mùa thi"))
                .andExpect(jsonPath("$.content[0].activityType").value("Hoạt động tình nguyện"));
    }

    @Test
    @DisplayName("10. Bộ lọc: Lọc theo upcoming (sắp diễn ra vs đã diễn ra)")
    void filterByUpcoming() throws Exception {
        Event pastEvent = createEventWithCustom("Sự kiện quá khứ", 10, "Học thuật", Instant.now().minus(5, ChronoUnit.DAYS));
        Event futureEvent = createEventWithCustom("Sự kiện tương lai", 10, "Học thuật", Instant.now().plus(5, ChronoUnit.DAYS));

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), pastEvent.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), futureEvent.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // upcoming = true -> chỉ sự kiện tương lai
        mockMvc.perform(get("/api/v1/me/history?upcoming=true")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện tương lai"));

        // upcoming = false -> chỉ sự kiện quá khứ
        mockMvc.perform(get("/api/v1/me/history?upcoming=false")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện quá khứ"));
    }

    @Test
    @DisplayName("11. Bộ lọc: Lọc theo năm học và học kỳ (academicYear & semester)")
    void filterByAcademicYearAndSemester() throws Exception {
        // Sự kiện HK1 năm học 2026-2027 (Tháng 10/2026)
        Instant sem1Time = Instant.parse("2026-10-15T09:00:00Z");
        Event sem1Event = createEventWithCustom("Sự kiện HK1", 10, "Học thuật", sem1Time);

        // Sự kiện HK2 năm học 2026-2027 (Tháng 03/2027)
        Instant sem2Time = Instant.parse("2027-03-20T09:00:00Z");
        Event sem2Event = createEventWithCustom("Sự kiện HK2", 10, "Học thuật", sem2Time);

        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), sem1Event.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), sem2Event.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now(), Instant.now()
        ));

        // Lọc HK1 năm học 2026-2027
        mockMvc.perform(get("/api/v1/me/history?academicYear=2026-2027&semester=1")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện HK1"));

        // Lọc HK2 năm học 2026-2027
        mockMvc.perform(get("/api/v1/me/history?academicYear=2026-2027&semester=2")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện HK2"));

        // Lọc cả năm học 2026-2027 (không truyền semester) -> cả 2 sự kiện
        mockMvc.perform(get("/api/v1/me/history?academicYear=2026-2027")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)));
    }

    private void saveRegistration(UUID eventId, UUID studentId, RegistrationStatus status, Instant createdAt) {
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), eventId, studentId, status, createdAt, createdAt
        ));
    }

    @Test
    @DisplayName("12. Hủy rồi đăng ký lại cùng sự kiện -> chỉ 1 item, registrationStatus REGISTERED, totalElements 1")
    void cancelledThenReRegisteredReturnsSingleItem() throws Exception {
        Event event = createEvent("Sự kiện đăng ký lại", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.CANCELLED, now.minus(1, ChronoUnit.HOURS));
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now);

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("NOT_CHECKED_IN"));
    }

    @Test
    @DisplayName("13. Hủy, đăng ký lại rồi điểm danh -> 1 item ACCEPTED, lọc attendanceStatus=ACCEPTED cũng 1 item")
    void cancelledThenReRegisteredAndAttendedReturnsSingleAcceptedItem() throws Exception {
        Event event = createEvent("Sự kiện đăng ký lại và điểm danh", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.CANCELLED, now.minus(1, ChronoUnit.HOURS));
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now);
        attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), event.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", now
        ));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"));

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=ACCEPTED")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"));
    }

    @Test
    @DisplayName("14. Chỉ có 1 đăng ký đã CANCELLED -> vẫn hiện 1 item CANCELLED, NOT_CHECKED_IN")
    void onlyCancelledRegistrationStillShown() throws Exception {
        Event event = createEvent("Sự kiện đã hủy", 10);
        saveRegistration(event.getId(), student1Id, RegistrationStatus.CANCELLED, Instant.now());

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("NOT_CHECKED_IN"));
    }

    @Test
    @DisplayName("15. Phân trang sau khử trùng: 3 sự kiện (1 sự kiện có 2 registration), size=2 -> totalElements 3, totalPages 2, không lặp eventId")
    void paginationCountsEventsNotRegistrations() throws Exception {
        Instant base = Instant.now().plus(2, ChronoUnit.DAYS);
        Event e1 = createEventWithCustom("Sự kiện phân trang 1", 10, "Hội thảo khoa học", base);
        Event e2 = createEventWithCustom("Sự kiện phân trang 2", 10, "Hội thảo khoa học", base.plus(1, ChronoUnit.DAYS));
        Event e3 = createEventWithCustom("Sự kiện phân trang 3", 10, "Hội thảo khoa học", base.plus(2, ChronoUnit.DAYS));

        Instant now = Instant.now();
        saveRegistration(e1.getId(), student1Id, RegistrationStatus.REGISTERED, now);
        saveRegistration(e2.getId(), student1Id, RegistrationStatus.CANCELLED, now.minus(1, ChronoUnit.HOURS));
        saveRegistration(e2.getId(), student1Id, RegistrationStatus.REGISTERED, now);
        saveRegistration(e3.getId(), student1Id, RegistrationStatus.REGISTERED, now);

        String page0 = mockMvc.perform(get("/api/v1/me/history?page=0&size=2")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andReturn().getResponse().getContentAsString();

        String page1 = mockMvc.perform(get("/api/v1/me/history?page=1&size=2")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andReturn().getResponse().getContentAsString();

        List<String> ids0 = JsonPath.read(page0, "$.content[*].eventId");
        List<String> ids1 = JsonPath.read(page1, "$.content[*].eventId");
        Set<String> all = new HashSet<>(ids0);
        all.addAll(ids1);

        assertThat(all).hasSize(3)
                .containsExactlyInAnyOrder(e1.getId().toString(), e2.getId().toString(), e3.getId().toString());
    }

    // ===================== QE-58 / QE-154: Evidence & Appeal trên lịch sử =====================

    private UUID saveAttendance(UUID eventId, UUID studentId, String method, String status, Instant recordedAt) {
        Attendance attendance = attendanceRepository.saveAndFlush(
                new Attendance(UUID.randomUUID(), eventId, studentId, method, status, recordedAt));
        return attendance.getId();
    }

    private UUID saveEvidence(UUID attendanceId, UUID eventId, UUID studentId, Instant createdAt,
                              Instant reviewedAt, String rejectionReason) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'image/jpeg', 1024, ?, ?, ?)
                """,
                id, attendanceId, eventId, studentId, studentId,
                "evidence/" + UUID.randomUUID() + ".jpg",
                reviewedAt != null ? Timestamp.from(reviewedAt) : null,
                rejectionReason,
                Timestamp.from(createdAt));
        return id;
    }

    /** Minh chứng có file ảnh thật trong storage để gọi được {@code /review/evidences/{id}/file}. */
    private UUID saveStoredEvidence(UUID attendanceId, UUID eventId, UUID studentId, Instant createdAt,
                                    Instant reviewedAt, String rejectionReason, byte[] content) {
        UUID id = UUID.randomUUID();
        String key = id + ".png";
        evidenceStoragePort.put(key, content);
        storedKeys.add(key);
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'image/png', ?, ?, ?, ?)
                """,
                id, attendanceId, eventId, studentId, studentId, key, content.length,
                reviewedAt != null ? Timestamp.from(reviewedAt) : null,
                rejectionReason,
                Timestamp.from(createdAt));
        return id;
    }

    private UUID saveAppeal(UUID eventId, UUID studentId, UUID attendanceId, int round, String assignedRole,
                            String category, String status, UUID parentAppealId, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO appeals (id, event_id, student_id, attendance_id, round, assigned_role,
                    parent_appeal_id, category, status, reason, t0_anchor_at, deadline_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'Lý do khiếu nại', ?, ?, ?)
                """,
                id, eventId, studentId, attendanceId, round, assignedRole, parentAppealId, category, status,
                Timestamp.from(createdAt.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(createdAt.plus(5, ChronoUnit.DAYS)),
                Timestamp.from(createdAt));
        return id;
    }

    @Test
    @DisplayName("16. Evidence đang chờ duyệt -> attendanceStatus PENDING (không phải ACCEPTED), evidenceStatus PENDING; bộ lọc khớp đúng trạng thái")
    void pendingEvidenceIsNotShownAsAccepted() throws Exception {
        Event event = createEvent("Sự kiện nộp minh chứng chờ duyệt", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "PENDING", now);
        saveEvidence(attendanceId, event.getId(), student1Id, now, null, null);

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].method").value("EVIDENCE"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").doesNotExist())
                .andExpect(jsonPath("$.content[0].appealStatus").doesNotExist());

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=ACCEPTED")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=NOT_CHECKED_IN")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)));

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=PENDING")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("PENDING"));
    }

    @Test
    @DisplayName("17. Evidence bị BCS từ chối -> attendanceStatus REJECTED, evidenceStatus REJECTED kèm lý do")
    void rejectedEvidenceShowsReason() throws Exception {
        Event event = createEvent("Sự kiện minh chứng bị từ chối", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(2, ChronoUnit.HOURS));
        saveEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.HOURS), now, "Ảnh không rõ mặt");

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=REJECTED")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").value("Ảnh không rõ mặt"));
    }

    @Test
    @DisplayName("18. Khiếu nại: hiện đơn mới nhất (Vòng 1 PENDING, sau khi phúc khảo hiện Vòng 2) và vẫn chỉ 1 item/sự kiện")
    void latestAppealIsShown() throws Exception {
        Event event = createEvent("Sự kiện có khiếu nại", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(3, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(2, ChronoUnit.DAYS));
        saveEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.DAYS), now.minus(2, ChronoUnit.DAYS), "Sai sự kiện");
        UUID round1 = saveAppeal(event.getId(), student1Id, attendanceId, 1, "CVHT", "EVIDENCE_REJECTED",
                "PENDING", null, now.minus(1, ChronoUnit.DAYS));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].appealStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].appealRound").value(1));

        jdbcTemplate.update("UPDATE appeals SET status = 'REJECTED', decided_at = now() WHERE id = ?", round1);
        saveAppeal(event.getId(), student1Id, attendanceId, 2, "EVENT_OWNER", "EVIDENCE_REJECTED",
                "PENDING", round1, now);

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].appealStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].appealRound").value(2));
    }

    @Test
    @DisplayName("19. Từ chối trước rồi QR hợp lệ sau -> 1 item ACCEPTED; minh chứng bị ghi đè SUPERSEDED_BY_ACCEPTED không hiện")
    void acceptedAttendanceWinsOverRejectedAndSupersededEvidenceHidden() throws Exception {
        Event event = createEvent("Sự kiện QR ghi đè minh chứng", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID evidenceAttendance = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(1, ChronoUnit.HOURS));
        saveEvidence(evidenceAttendance, event.getId(), student1Id, now.minus(1, ChronoUnit.HOURS), now, "SUPERSEDED_BY_ACCEPTED");
        saveAttendance(event.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", now.minus(2, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].method").value("DYNAMIC_QR"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").doesNotExist())
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").doesNotExist());
    }

    @Test
    @DisplayName("20. Biên học kỳ theo giờ VN: 01:00 sáng 01/09 (VN) thuộc HK1; 00:30 sáng 01/02 (VN) thuộc HK2, không thuộc HK1")
    void semesterFilterUsesVietnamTimeBoundaries() throws Exception {
        // 2026-09-01 01:00 GMT+7 = 2026-08-31 18:00 UTC (trước đây bị loại khỏi HK1 do tính theo UTC)
        Event earlySem1 = createEventWithCustom("Sự kiện sáng sớm 01/09", 10, "Học thuật",
                Instant.parse("2026-08-31T18:00:00Z"));
        // 2027-02-01 00:30 GMT+7 = 2027-01-31 17:30 UTC (trước đây bị tính nhầm vào HK1)
        Event earlySem2 = createEventWithCustom("Sự kiện nửa đêm 01/02", 10, "Học thuật",
                Instant.parse("2027-01-31T17:30:00Z"));
        saveRegistration(earlySem1.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now());
        saveRegistration(earlySem2.getId(), student1Id, RegistrationStatus.REGISTERED, Instant.now());

        mockMvc.perform(get("/api/v1/me/history?academicYear=2026-2027&semester=1")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện sáng sớm 01/09"));

        mockMvc.perform(get("/api/v1/me/history?academicYear=2026-2027&semester=2")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("Sự kiện nửa đêm 01/02"));
    }

    // ------------------------------------------------------------------ attendanceId (QE-58 / QE-156)

    @Test
    @DisplayName("21. attendanceId: vắng mặt khi NOT_CHECKED_IN; QR ACCEPTED -> id bản ghi điểm danh")
    void attendanceIdFollowsDisplayedAttendance() throws Exception {
        Instant now = Instant.now();
        Event notChecked = createEventWithCustom("Sự kiện chưa điểm danh", 10, "Hội thảo khoa học",
                now.plus(3, ChronoUnit.DAYS));
        Event checked = createEventWithCustom("Sự kiện đã điểm danh QR", 10, "Hội thảo khoa học",
                now.plus(2, ChronoUnit.DAYS));
        saveRegistration(notChecked.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        saveRegistration(checked.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(checked.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", now);

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=NOT_CHECKED_IN")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].eventId").value(notChecked.getId().toString()))
                .andExpect(jsonPath("$.content[0].attendanceId").doesNotExist());

        mockMvc.perform(get("/api/v1/me/history?attendanceStatus=ACCEPTED")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].attendanceId").value(attendanceId.toString()));
    }

    @Test
    @DisplayName("22. attendanceId lấy theo minh chứng: minh chứng bị từ chối ở bản ghi A, bản ghi B mới hơn không có minh chứng -> trả A")
    void attendanceIdComesFromEvidenceWhenPresent() throws Exception {
        Event event = createEvent("Sự kiện minh chứng và bản ghi mới hơn", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID withEvidence = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(3, ChronoUnit.HOURS));
        saveEvidence(withEvidence, event.getId(), student1Id, now.minus(3, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS),
                "Ảnh mờ");
        UUID newer = saveAttendance(event.getId(), student1Id, "GPS", "PENDING", now.minus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                // attendanceStatus vẫn theo bản ghi mới nhất (B), attendanceId theo minh chứng (A)
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].attendanceId").value(withEvidence.toString()))
                .andExpect(jsonPath("$.content[0].attendanceId").value(not(newer.toString())));
    }

    @Test
    @DisplayName("23. Luồng FE: lấy attendanceId từ lịch sử để nộp khiếu nại EVIDENCE_REJECTED -> 201")
    void attendanceIdFromHistoryIsAcceptedByAppealSubmission() throws Exception {
        Event event = createEvent("Sự kiện khiếu nại minh chứng", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(2, ChronoUnit.HOURS));
        saveEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS),
                "Ảnh không rõ mặt");

        String history = mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String fromHistory = JsonPath.read(history, "$.content[0].attendanceId");

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/appeals")
                        .header("Authorization", "Bearer " + student1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"EVIDENCE_REJECTED\",\"attendanceId\":\"" + fromHistory
                                + "\",\"reason\":\"Ảnh có rõ mặt, nhờ thầy cô xem lại.\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attendanceId").value(attendanceId.toString()))
                .andExpect(jsonPath("$.category").value("EVIDENCE_REJECTED"));
    }

    // ------------------------------------------------------------------ evidenceId (QE-24 / QE-162)

    @Test
    @DisplayName("24. evidenceId: minh chứng ACCEPTED -> có evidenceId và SV xem được ảnh qua /review/evidences/{id}/file")
    void acceptedEvidenceExposesEvidenceIdAndFileIsViewable() throws Exception {
        Event event = createEvent("Sự kiện minh chứng đã duyệt", 10);
        Instant now = Instant.now();
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 8, 8);
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "ACCEPTED", now.minus(2, ChronoUnit.HOURS));
        UUID evidenceId = saveStoredEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS), null, png);

        String history = mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].evidenceId").value(evidenceId.toString()))
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String fromHistory = JsonPath.read(history, "$.content[0].evidenceId");

        byte[] body = mockMvc.perform(get("/api/v1/review/evidences/" + fromHistory + "/file")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(body).isEqualTo(png);
    }

    @Test
    @DisplayName("25. evidenceId: minh chứng REJECTED -> evidenceId của đúng bản bị từ chối, kèm lý do")
    void rejectedEvidenceExposesEvidenceId() throws Exception {
        Event event = createEvent("Sự kiện minh chứng bị từ chối có id", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(2, ChronoUnit.HOURS));
        UUID evidenceId = saveEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS), "Ảnh không rõ mặt");

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].evidenceId").value(evidenceId.toString()))
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").value("Ảnh không rõ mặt"));
    }

    @Test
    @DisplayName("26. evidenceId: nộp lại sau khi bị từ chối -> evidenceId là bản mới PENDING, không phải bản cũ")
    void resubmittedPendingEvidenceExposesNewestEvidenceId() throws Exception {
        Event event = createEvent("Sự kiện nộp lại minh chứng", 10);
        Instant now = Instant.now();
        saveRegistration(event.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        UUID oldAttendance = saveAttendance(event.getId(), student1Id, "EVIDENCE", "REJECTED", now.minus(3, ChronoUnit.HOURS));
        UUID oldEvidence = saveEvidence(oldAttendance, event.getId(), student1Id, now.minus(3, ChronoUnit.HOURS),
                now.minus(2, ChronoUnit.HOURS), "Ảnh mờ");
        UUID newAttendance = saveAttendance(event.getId(), student1Id, "EVIDENCE", "PENDING", now.minus(1, ChronoUnit.HOURS));
        UUID newEvidence = saveEvidence(newAttendance, event.getId(), student1Id, now.minus(1, ChronoUnit.HOURS), null, null);

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].evidenceId").value(newEvidence.toString()))
                .andExpect(jsonPath("$.content[0].evidenceId").value(not(oldEvidence.toString())))
                .andExpect(jsonPath("$.content[0].attendanceId").value(newAttendance.toString()))
                .andExpect(jsonPath("$.content[0].evidenceRejectionReason").doesNotExist());
    }

    @Test
    @DisplayName("27. evidenceId: sự kiện CANCELLED và đăng ký CANCELLED vẫn trả evidenceId, SV vẫn xem được ảnh")
    void cancelledEventStillExposesEvidenceId() throws Exception {
        Event event = createEvent("Sự kiện đã hủy có minh chứng", 10);
        event.setStatus(EventStatus.CANCELLED);
        eventRepository.saveAndFlush(event);
        Instant now = Instant.now();
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 8, 8);
        saveRegistration(event.getId(), student1Id, RegistrationStatus.CANCELLED, now.minus(1, ChronoUnit.DAYS));
        UUID attendanceId = saveAttendance(event.getId(), student1Id, "EVIDENCE", "PENDING", now.minus(2, ChronoUnit.HOURS));
        UUID evidenceId = saveStoredEvidence(attendanceId, event.getId(), student1Id, now.minus(2, ChronoUnit.HOURS),
                null, null, png);

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.content[0].evidenceStatus").value("PENDING"))
                .andExpect(jsonPath("$.content[0].evidenceId").value(evidenceId.toString()));

        mockMvc.perform(get("/api/v1/review/evidences/" + evidenceId + "/file")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("28. evidenceId: vắng mặt khi không có minh chứng hoặc minh chứng bị QR ghi đè; file đã dọn theo lưu trữ -> /file 404")
    void evidenceIdAbsentWithoutEvidenceAndRetentionDeletedFileIs404() throws Exception {
        Instant now = Instant.now();
        Event qrOnly = createEventWithCustom("Sự kiện chỉ QR", 10, "Hội thảo khoa học", now.plus(3, ChronoUnit.DAYS));
        Event superseded = createEventWithCustom("Sự kiện minh chứng bị ghi đè", 10, "Hội thảo khoa học",
                now.plus(4, ChronoUnit.DAYS));
        Event retained = createEventWithCustom("Sự kiện minh chứng đã dọn", 10, "Hội thảo khoa học",
                now.plus(5, ChronoUnit.DAYS));
        saveRegistration(qrOnly.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        saveRegistration(superseded.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        saveRegistration(retained.getId(), student1Id, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.DAYS));
        saveAttendance(qrOnly.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", now);
        UUID supersededAttendance = saveAttendance(superseded.getId(), student1Id, "EVIDENCE", "REJECTED",
                now.minus(1, ChronoUnit.HOURS));
        saveEvidence(supersededAttendance, superseded.getId(), student1Id, now.minus(1, ChronoUnit.HOURS), now,
                "SUPERSEDED_BY_ACCEPTED");
        saveAttendance(superseded.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED", now.minus(2, ChronoUnit.HOURS));
        UUID retainedAttendance = saveAttendance(retained.getId(), student1Id, "EVIDENCE", "ACCEPTED",
                now.minus(2, ChronoUnit.HOURS));
        UUID retainedEvidence = saveEvidence(retainedAttendance, retained.getId(), student1Id,
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS), null);
        jdbcTemplate.update("UPDATE attendance_evidences SET deleted_at = now() WHERE id = ?", retainedEvidence);

        String history = mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andReturn().getResponse().getContentAsString();

        List<Object> qrItem = JsonPath.read(history, "$.content[?(@.eventId == '" + qrOnly.getId() + "')].evidenceId");
        List<Object> supersededItem = JsonPath.read(history,
                "$.content[?(@.eventId == '" + superseded.getId() + "')].evidenceId");
        List<String> retainedItem = JsonPath.read(history,
                "$.content[?(@.eventId == '" + retained.getId() + "')].evidenceId");
        assertThat(qrItem).isEmpty();
        assertThat(supersededItem).isEmpty();
        // Bản ghi vẫn còn (chỉ file bị dọn) nên lịch sử vẫn hiện trạng thái và id; FE xử lý 404 khi xem ảnh.
        assertThat(retainedItem).containsExactly(retainedEvidence.toString());

        mockMvc.perform(get("/api/v1/review/evidences/" + retainedEvidence + "/file")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isNotFound());
    }
}
