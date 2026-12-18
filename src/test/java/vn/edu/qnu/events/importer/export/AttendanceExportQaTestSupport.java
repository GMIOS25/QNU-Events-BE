package vn.edu.qnu.events.importer.export;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Package-private PostgreSQL 17 seeding, cleanup, and CSV/XLSX/OOXML inspection support
 * for QE-63 QA integration tests.
 */
final class AttendanceExportQaTestSupport {

    static final String EXPORT_PATH = "/api/v1/events/{id}/export";
    static final String PARTICIPANTS_PATH = "/api/v1/events/{id}/participants";
    static final String ADMIN_EXPORT_EVENTS_PATH = "/api/v1/admin/exports/events";
    static final String EXPORT_DEPARTMENTS_PATH = "/api/v1/exports/departments";
    static final String AUDIT_LOGS_PATH = "/api/v1/admin/audit-logs";
    static final String DUMMY_BCRYPT = "$2a$12$e8rG72M38K/f8l1h5VqEee3WvXQ69kK2mH8L2H.8B8x9o2K6i3zG";
    static final Pattern XML_FORMULA_TAG_PATTERN = Pattern.compile("<f(\\s|>)");

    record MintedSession(UUID sessionId, String token) {
    }

    private final JdbcClient jdbcClient;
    private final EventRepository eventRepository;
    private final RegistrationRepository registrationRepository;
    private final AuthSessionRepository authSessionRepository;
    private final JwtService jwtService;
    private final EvidenceStoragePort evidenceStoragePort;

    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<String> createdBulkLoginPrefixes = new ArrayList<>();
    private final List<UUID> createdSessionIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();
    private final List<UUID> createdDepartmentIds = new ArrayList<>();
    private final List<String> createdStorageKeys = new ArrayList<>();

    AttendanceExportQaTestSupport(
            JdbcClient jdbcClient,
            EventRepository eventRepository,
            RegistrationRepository registrationRepository,
            AuthSessionRepository authSessionRepository,
            JwtService jwtService,
            EvidenceStoragePort evidenceStoragePort
    ) {
        this.jdbcClient = jdbcClient;
        this.eventRepository = eventRepository;
        this.registrationRepository = registrationRepository;
        this.authSessionRepository = authSessionRepository;
        this.jwtService = jwtService;
        this.evidenceStoragePort = evidenceStoragePort;
    }

    UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId)
                .query(UUID.class)
                .single();
    }

    UUID createDepartment(String code, String name) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO org_department (id, code, name, is_academic_faculty)
                VALUES (:id, :code, :name, true)
                """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
        createdDepartmentIds.add(id);
        return id;
    }

    UUID createClass(String code, String name, String facultyName, UUID departmentId) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO org_class (id, code, name, faculty_name, cohort_year, department_id)
                VALUES (:id, :code, :name, :facultyName, 49, :departmentId)
                """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .param("facultyName", facultyName)
                .param("departmentId", departmentId)
                .update();
        createdClassIds.add(id);
        return id;
    }

    UUID createUser(
            String loginId,
            List<String> roles,
            String fullName,
            String studentCode,
            UUID classId,
            String email,
            String googleSub
    ) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status, email, google_sub)
                VALUES (:id, :loginId, :pwHash, :fullName, :studentCode, :classId, 'ACTIVE', :email, :googleSub)
                """)
                .param("id", id)
                .param("loginId", loginId)
                .param("pwHash", DUMMY_BCRYPT)
                .param("fullName", fullName)
                .param("studentCode", studentCode)
                .param("classId", classId)
                .param("email", email)
                .param("googleSub", googleSub)
                .update();
        if (roles != null) {
            for (String role : roles) {
                jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, :role)")
                        .param("id", id)
                        .param("role", role)
                        .update();
            }
        }
        createdUserIds.add(id);
        return id;
    }

    UUID createStudent(String loginId, String studentCode, String fullName, UUID classId) {
        return createUser(loginId, List.of("STUDENT"), fullName, studentCode, classId, null, null);
    }

    void insertStudentProfile(
            UUID userId,
            String personalEmail,
            String idCard,
            LocalDate birthDate,
            String gender
    ) {
        jdbcClient.sql("""
                INSERT INTO student_profile (user_id, personal_email, id_card, birth_date, gender)
                VALUES (:userId, :personalEmail, :idCard, :birthDate, :gender)
                """)
                .param("userId", userId)
                .param("personalEmail", personalEmail)
                .param("idCard", idCard)
                .param("birthDate", birthDate != null ? Date.valueOf(birthDate) : null)
                .param("gender", gender)
                .update();
    }

    void assignBcs(UUID userId, UUID classId, UUID assignedBy) {
        jdbcClient.sql("""
                INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by)
                VALUES (:id, :userId, :classId, :assignedBy)
                """)
                .param("id", UUID.randomUUID())
                .param("userId", userId)
                .param("classId", classId)
                .param("assignedBy", assignedBy)
                .update();
    }

    MintedSession mintToken(UUID userId, List<String> roles, UUID classId) {
        int authVersion = jdbcClient.sql("SELECT auth_version FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(Integer.class)
                .single();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(1, ChronoUnit.DAYS);
        AuthSession session = authSessionRepository.saveAndFlush(new AuthSession(null, userId, now, expiresAt));
        createdSessionIds.add(session.getId());
        String token = jwtService.createToken(userId, session.getId(), roles, classId, expiresAt, authVersion);
        return new MintedSession(session.getId(), token);
    }

    void revokeSession(UUID sessionId) {
        jdbcClient.sql("UPDATE auth_session SET revoked_at = :revokedAt WHERE id = :id")
                .param("revokedAt", Timestamp.from(Instant.now()))
                .param("id", sessionId)
                .update();
    }

    Event createEvent(
            UUID ownerId,
            String title,
            String activityType,
            EventStatus status,
            AttendanceMethod method,
            Instant startAt,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt,
            Instant evidenceDeadline,
            int quotaTotal,
            int points,
            Set<UUID> audienceClassIds,
            String bannerUrl,
            Double gpsLat,
            Double gpsLng
    ) {
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện QA QE-63",
                "Hội trường A - ĐH Quy Nhơn",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(2, ChronoUnit.HOURS),
                attendanceOpenAt,
                attendanceCloseAt,
                method,
                10,
                3,
                quotaTotal,
                activityType,
                points,
                audienceClassIds
        );
        event.setStatus(status);
        if (status == EventStatus.PUBLISHED) {
            event.setPublishedAt(Instant.now());
        }
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());

        if (bannerUrl != null || gpsLat != null || gpsLng != null || evidenceDeadline != null) {
            jdbcClient.sql("""
                    UPDATE events
                    SET banner_url = COALESCE(:bannerUrl, banner_url),
                        gps_lat = COALESCE(:gpsLat, gps_lat),
                        gps_lng = COALESCE(:gpsLng, gps_lng),
                        evidence_deadline = COALESCE(:evidenceDeadline, evidence_deadline)
                    WHERE id = :id
                    """)
                    .param("bannerUrl", bannerUrl)
                    .param("gpsLat", gpsLat)
                    .param("gpsLng", gpsLng)
                    .param("evidenceDeadline", evidenceDeadline != null ? Timestamp.from(evidenceDeadline) : null)
                    .param("id", saved.getId())
                    .update();
        }
        return saved;
    }

    void insertRegistration(
            UUID eventId,
            UUID studentId,
            RegistrationStatus status,
            Instant createdAt,
            Long waitOrder
    ) {
        Registration reg = new Registration(UUID.randomUUID(), eventId, studentId, status, createdAt, createdAt);
        reg.setWaitOrder(waitOrder);
        if (status == RegistrationStatus.WAITING_LIST) {
            reg.setWaitingAt(createdAt);
        }
        registrationRepository.saveAndFlush(reg);
    }

    UUID insertAttendance(
            UUID eventId,
            UUID studentId,
            String method,
            String status,
            Instant recordedAt,
            Double gpsLat,
            Double gpsLng,
            Double gpsAccuracy,
            Double distanceMeters,
            String suspiciousReason
    ) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO attendances (
                    id, event_id, student_id, method, status, recorded_at, created_at,
                    gps_lat, gps_lng, gps_accuracy, checkin_distance_meters, suspicious_flag, suspicious_reason
                )
                VALUES (
                    :id, :eventId, :studentId, :method, :status, :recordedAt, :recordedAt,
                    :gpsLat, :gpsLng, :gpsAccuracy, :distanceMeters, :suspiciousFlag, :suspiciousReason
                )
                """)
                .param("id", id)
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("status", status)
                .param("recordedAt", Timestamp.from(recordedAt))
                .param("gpsLat", gpsLat)
                .param("gpsLng", gpsLng)
                .param("gpsAccuracy", gpsAccuracy)
                .param("distanceMeters", distanceMeters)
                .param("suspiciousFlag", suspiciousReason != null)
                .param("suspiciousReason", suspiciousReason)
                .update();
        return id;
    }

    UUID insertEvidenceRow(
            UUID attendanceId,
            UUID eventId,
            UUID studentId,
            UUID submittedBy,
            boolean isProxy,
            String storageKey,
            String mimeType,
            int sizeBytes,
            String rejectionReason
    ) {
        UUID id = UUID.randomUUID();
        Timestamp reviewedAt = rejectionReason != null ? Timestamp.from(Instant.now()) : null;
        jdbcClient.sql("""
                INSERT INTO attendance_evidences (
                    id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason
                )
                VALUES (
                    :id, :attId, :eventId, :studentId, :submittedBy, :isProxy,
                    :storageKey, :mimeType, :sizeBytes, :reviewedAt, :rejectionReason
                )
                """)
                .param("id", id)
                .param("attId", attendanceId)
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("submittedBy", submittedBy)
                .param("isProxy", isProxy)
                .param("storageKey", storageKey)
                .param("mimeType", mimeType)
                .param("sizeBytes", sizeBytes)
                .param("reviewedAt", reviewedAt)
                .param("rejectionReason", rejectionReason)
                .update();
        return id;
    }

    void insertAttemptRow(
            UUID eventId,
            UUID studentId,
            String method,
            String idempotencyKey,
            String responseBodyJson
    ) {
        jdbcClient.sql("""
                INSERT INTO attendance_attempts (
                    id, event_id, student_id, method, idempotency_key, outcome, counted, http_status, response_body
                )
                VALUES (:id, :eventId, :studentId, :method, :key, 'ACCEPTED', true, 200, CAST(:body AS jsonb))
                """)
                .param("id", UUID.randomUUID())
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("key", idempotencyKey)
                .param("body", responseBodyJson)
                .update();
    }

    void insertAppealRow(
            UUID eventId,
            UUID studentId,
            UUID attendanceId,
            String reason,
            String attachmentsJson,
            String decisionNote
    ) {
        Instant now = Instant.now();
        jdbcClient.sql("""
                INSERT INTO appeals (
                    id, event_id, student_id, attendance_id, round, assigned_role, category, status,
                    reason, attachments, t0_anchor_at, deadline_at, decision_note
                )
                VALUES (
                    :id, :eventId, :studentId, :attendanceId, 1, 'CVHT', 'EVIDENCE_REJECTED', 'REJECTED',
                    :reason, CAST(:attachments AS jsonb), :t0, :deadline, :decisionNote
                )
                """)
                .param("id", UUID.randomUUID())
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("attendanceId", attendanceId)
                .param("reason", reason)
                .param("attachments", attachmentsJson)
                .param("t0", Timestamp.from(now.minus(1, ChronoUnit.HOURS)))
                .param("deadline", Timestamp.from(now.plus(48, ChronoUnit.HOURS)))
                .param("decisionNote", decisionNote)
                .update();
    }

    void trackStorageKey(String storageKey) {
        if (storageKey != null && !storageKey.isBlank()) {
            createdStorageKeys.add(storageKey);
        }
    }

    void trackBulkLoginPrefix(String prefix) {
        if (prefix != null && !prefix.isBlank()) {
            createdBulkLoginPrefixes.add(prefix);
        }
    }

    void cleanup() {
        for (UUID eventId : createdEventIds) {
            for (String table : List.of(
                    "appeals",
                    "attendance_evidences",
                    "attendance_attempts",
                    "attendances",
                    "registrations",
                    "event_pools",
                    "event_audience"
            )) {
                jdbcClient.sql("DELETE FROM " + table + " WHERE event_id = :eventId")
                        .param("eventId", eventId)
                        .update();
            }
            jdbcClient.sql("DELETE FROM events WHERE id = :eventId")
                    .param("eventId", eventId)
                    .update();
        }
        createdEventIds.clear();

        for (String key : createdStorageKeys) {
            try {
                evidenceStoragePort.delete(key);
            } catch (RuntimeException ignored) {
                // Best-effort cleanup of test-uploaded files
            }
        }
        createdStorageKeys.clear();

        if (!createdUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM bcs_class_assignment WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM advisor_class_assignment WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            // Detach class_id & lock users referenced by immutable audit_logs before deleting classes
            jdbcClient.sql("""
                    UPDATE app_user u
                    SET class_id = NULL, status = 'LOCKED'
                    WHERE u.id IN (:ids)
                      AND EXISTS (SELECT 1 FROM audit_logs a WHERE a.actor_id = u.id)
                    """)
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("""
                    DELETE FROM app_user u
                    WHERE u.id IN (:ids)
                      AND NOT EXISTS (SELECT 1 FROM audit_logs a WHERE a.actor_id = u.id)
                    """)
                    .param("ids", createdUserIds)
                    .update();
            createdUserIds.clear();
        }

        for (String prefix : createdBulkLoginPrefixes) {
            jdbcClient.sql("""
                    DELETE FROM app_user u
                    WHERE u.login_id LIKE :pattern
                      AND NOT EXISTS (SELECT 1 FROM audit_logs a WHERE a.actor_id = u.id)
                    """)
                    .param("pattern", prefix + "%")
                    .update();
        }
        createdBulkLoginPrefixes.clear();

        if (!createdSessionIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM auth_session WHERE id IN (:ids)")
                    .param("ids", createdSessionIds)
                    .update();
            createdSessionIds.clear();
        }

        for (UUID classId : createdClassIds) {
            jdbcClient.sql("DELETE FROM bcs_class_assignment WHERE class_id = :id")
                    .param("id", classId)
                    .update();
            jdbcClient.sql("DELETE FROM advisor_class_assignment WHERE class_id = :id")
                    .param("id", classId)
                    .update();
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id")
                    .param("id", classId)
                    .update();
        }
        createdClassIds.clear();

        for (UUID deptId : createdDepartmentIds) {
            jdbcClient.sql("DELETE FROM org_department WHERE id = :id")
                    .param("id", deptId)
                    .update();
        }
        createdDepartmentIds.clear();
    }

    static byte[] createValidPngBytes() throws IOException {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(22, 119, 255));
        g.fillRect(0, 0, 32, 32);
        g.setColor(Color.WHITE);
        g.fillRect(6, 6, 20, 20);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    static String decodeUtf8CsvStrippingBom(byte[] csvBytes) throws CharacterCodingException {
        assertThat(csvBytes).hasSizeGreaterThanOrEqualTo(3);
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

        String decoded = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(csvBytes, 3, csvBytes.length - 3))
                .toString();
        assertThat(decoded).doesNotContain("\uFFFD");
        return decoded;
    }

    static List<CSVRecord> parseCsvRecords(byte[] csvBytes) throws IOException {
        String text = decodeUtf8CsvStrippingBom(csvBytes);
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(text))) {
            return parser.getRecords();
        }
    }

    static XSSFWorkbook parseXlsx(byte[] xlsxBytes) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes));
    }

    static Map<String, String> readAllXlsxXmlEntries(byte[] xlsxBytes) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        Path tempZip = Files.createTempFile("qa-xlsx-", ".zip");
        try {
            Files.write(tempZip, xlsxBytes);
            try (ZipFile zipFile = new ZipFile(tempZip.toFile(), StandardCharsets.UTF_8)) {
                var enumEntries = zipFile.entries();
                while (enumEntries.hasMoreElements()) {
                    ZipEntry entry = enumEntries.nextElement();
                    String name = entry.getName();
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (!entry.isDirectory() && (lower.endsWith(".xml") || lower.endsWith(".rels"))) {
                        try (InputStream is = zipFile.getInputStream(entry)) {
                            entries.put(name, new String(is.readAllBytes(), StandardCharsets.UTF_8));
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(tempZip);
        }
        return entries;
    }

    static void assertStandardSecurityHeaders(MockHttpServletResponse response) {
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("no-store")
                .contains("private");
        assertThat(response.getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Content-Security-Policy"))
                .isEqualTo("default-src 'none'; frame-ancestors 'none'");
    }

    static String shortTag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
