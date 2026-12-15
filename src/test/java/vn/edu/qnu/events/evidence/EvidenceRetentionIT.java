package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

/**
 * QE-204: job retention (QE-203) chỉ xóa bản online sau khi bản lưu trữ được đọc lại xác minh
 * ({@code backup_verified_at} trước {@code deleted_at}); lỗi sao lưu giữ nguyên bản online; chạy lại an toàn;
 * loại trừ khiếu nại đang mở; quét tệp mồ côi (A-QE42-03).
 */
@SpringBootTest(properties = "app.scheduling.enabled=false")
@ActiveProfiles("dev")
class EvidenceRetentionIT {

    private static final Path ONLINE_DIR;
    private static final Path ARCHIVE_DIR;

    static {
        try {
            Path base = Files.createTempDirectory("qe203-");
            ONLINE_DIR = Files.createDirectory(base.resolve("online"));
            ARCHIVE_DIR = Files.createDirectory(base.resolve("archive"));
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void storageDirs(DynamicPropertyRegistry registry) {
        registry.add("app.storage.evidence-dir", ONLINE_DIR::toString);
        registry.add("app.retention.archive-dir", ARCHIVE_DIR::toString);
    }

    @AfterAll
    static void removeDirs() throws IOException {
        try (Stream<Path> walk = Files.walk(ONLINE_DIR.getParent())) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Autowired private EvidenceRetentionService retentionService;
    @MockitoSpyBean private EvidenceArchivePort archive;
    @MockitoSpyBean private EvidenceStoragePort onlineStorage;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private UUID studentId;
    private UUID ownerId;
    private UUID classId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdAttendanceIds = new ArrayList<>();
    private final List<UUID> createdEvidenceIds = new ArrayList<>();
    private final List<UUID> createdAppealIds = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        studentId = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        classId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        emptyDir(ONLINE_DIR);
        emptyDir(ARCHIVE_DIR);
    }

    @AfterEach
    void tearDown() {
        createdAppealIds.forEach(id -> jdbcTemplate.update("DELETE FROM appeals WHERE id = ?", id));
        createdEvidenceIds.forEach(id -> jdbcTemplate.update("DELETE FROM attendance_evidences WHERE id = ?", id));
        createdAttendanceIds.forEach(id -> jdbcTemplate.update("DELETE FROM attendances WHERE id = ?", id));
        createdEventIds.forEach(id -> {
            jdbcTemplate.update("DELETE FROM event_audience WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", id);
        });
        createdAppealIds.clear();
        createdEvidenceIds.clear();
        createdAttendanceIds.clear();
        createdEventIds.clear();
    }

    // ------------------------------------------------------------------ fixtures

    private static void emptyDir(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private UUID eventEndedDaysAgo(long days) {
        Instant endAt = Instant.now().minus(days, ChronoUnit.DAYS);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(UUID.randomUUID(), ownerId, "Sự kiện retention " + UUID.randomUUID(),
                "Mô tả", "Hội trường A", startAt, endAt, startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), endAt.plus(15, ChronoUnit.MINUTES), AttendanceMethod.EVIDENCE,
                10, 3, 100, "Hội thảo khoa học", 10, Set.of(classId));
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(3, ChronoUnit.DAYS));
        UUID id = eventRepository.saveAndFlush(event).getId();
        createdEventIds.add(id);
        return id;
    }

    private record Stored(UUID id, String key, byte[] content) {
    }

    private Stored evidence(UUID eventId) throws Exception {
        byte[] content = EvidenceFileValidatorTest.createValidImage("png", 12, 12);
        UUID attendanceId = attendanceRepository.saveAndFlush(new Attendance(UUID.randomUUID(), eventId, studentId,
                "EVIDENCE", "PENDING", Instant.now().minus(200, ChronoUnit.DAYS))).getId();
        createdAttendanceIds.add(attendanceId);
        UUID id = UUID.randomUUID();
        String key = "ev_" + id + ".png";
        onlineStorage.put(key, content);
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes)
                VALUES (?, ?, ?, ?, ?, false, ?, 'image/png', ?)
                """, id, attendanceId, eventId, studentId, studentId, key, content.length);
        createdEvidenceIds.add(id);
        return new Stored(id, key, content);
    }

    private void appeal(UUID eventId, String status) {
        UUID id = UUID.randomUUID();
        createdAppealIds.add(id);
        Instant t0 = Instant.now().minus(140, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO appeals (id, event_id, student_id, round, assigned_role, category, status, reason,
                    t0_anchor_at, deadline_at, created_at)
                VALUES (?, ?, ?, 1, 'CVHT', 'EVIDENCE_REJECTED', ?, 'Lý do khiếu nại đủ dài', ?, ?, ?)
                """, id, eventId, studentId, status, Timestamp.from(t0),
                Timestamp.from(t0.plus(5, ChronoUnit.DAYS)), Timestamp.from(t0));
    }

    private Map<String, Object> row(UUID evidenceId) {
        return jdbcTemplate.queryForMap(
                "SELECT backup_verified_at, archived_at, deleted_at FROM attendance_evidences WHERE id = ?", evidenceId);
    }

    private List<String> audits(UUID evidenceId) {
        return jdbcTemplate.queryForList("""
                SELECT action || ':' || outcome || ':' || COALESCE(reason_code, '') FROM audit_logs
                WHERE target_type = 'ATTENDANCE_EVIDENCE' AND target_id = ? AND action LIKE 'EVIDENCE_ARCHIVE%'
                ORDER BY occurred_at
                """, String.class, evidenceId.toString());
    }

    private void assertArchived(Stored ev) throws IOException {
        Map<String, Object> r = row(ev.id());
        assertThat(r.get("backup_verified_at")).isNotNull();
        assertThat(r.get("deleted_at")).isNotNull();
        assertThat(r.get("archived_at")).isNotNull();
        assertThat(((Timestamp) r.get("backup_verified_at")).toInstant())
                .isBeforeOrEqualTo(((Timestamp) r.get("deleted_at")).toInstant());
        assertThat(Files.exists(ONLINE_DIR.resolve(ev.key()))).isFalse();
        assertThat(Files.readAllBytes(ARCHIVE_DIR.resolve(ev.key()))).isEqualTo(ev.content());
    }

    private void assertUntouched(Stored ev) throws IOException {
        Map<String, Object> r = row(ev.id());
        assertThat(r.get("deleted_at")).isNull();
        assertThat(r.get("archived_at")).isNull();
        assertThat(Files.readAllBytes(ONLINE_DIR.resolve(ev.key()))).isEqualTo(ev.content());
    }

    // ------------------------------------------------------------------ lưu trữ theo hạn

    @Test
    @DisplayName("1. Quá 150 ngày: sao lưu, đọc lại khớp, backup_verified_at <= deleted_at, xóa bản online, audit EVIDENCE_ARCHIVED")
    void expiredEvidenceIsArchivedAfterVerifiedBackup() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));

        retentionService.runOnce();

        assertArchived(ev);
        assertThat(audits(ev.id())).containsExactly("EVIDENCE_ARCHIVED:SUCCESS:");
    }

    @Test
    @DisplayName("2. Chưa đủ 150 ngày: không đụng tới")
    void evidenceWithinRetentionIsKept() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(149));

        retentionService.runOnce();

        assertUntouched(ev);
        assertThat(row(ev.id()).get("backup_verified_at")).isNull();
        assertThat(Files.exists(ARCHIVE_DIR.resolve(ev.key()))).isFalse();
    }

    @Test
    @DisplayName("3. Khiếu nại PENDING giữ nguyên; khiếu nại đã có kết quả không chặn lưu trữ")
    void pendingAppealBlocksButDecidedAppealDoesNot() throws Exception {
        UUID pendingEvent = eventEndedDaysAgo(151);
        Stored pending = evidence(pendingEvent);
        appeal(pendingEvent, "PENDING");
        UUID decidedEvent = eventEndedDaysAgo(151);
        Stored decided = evidence(decidedEvent);
        appeal(decidedEvent, "REJECTED");

        retentionService.runOnce();

        assertUntouched(pending);
        assertThat(row(pending.id()).get("backup_verified_at")).isNull();
        assertArchived(decided);
    }

    // ------------------------------------------------------------------ lỗi sao lưu giữ bản online

    @Test
    @DisplayName("4. Đọc lại bản lưu trữ sai checksum: giữ bản online, không ghi backup_verified_at; lần sau thành công")
    void archiveVerifyFailureKeepsOnlineAndRecoversLater() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        doReturn(Optional.of(new byte[] {1, 2, 3})).when(archive).get(eq(ev.key()));

        retentionService.runOnce();

        assertUntouched(ev);
        assertThat(row(ev.id()).get("backup_verified_at")).isNull();
        assertThat(audits(ev.id())).containsExactly("EVIDENCE_ARCHIVE_FAILED:REJECTED:ARCHIVE_VERIFY_FAILED");

        org.mockito.Mockito.reset(archive);
        retentionService.runOnce();

        assertArchived(ev);
        assertThat(audits(ev.id())).containsExactly(
                "EVIDENCE_ARCHIVE_FAILED:REJECTED:ARCHIVE_VERIFY_FAILED", "EVIDENCE_ARCHIVED:SUCCESS:");
    }

    @Test
    @DisplayName("5. Ghi kho lưu trữ lỗi: giữ bản online, không ghi backup_verified_at, audit STORAGE_ERROR")
    void archiveWriteFailureKeepsOnline() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        doThrow(new EvidenceStorageException("disk full")).when(archive).put(eq(ev.key()), org.mockito.ArgumentMatchers.any());

        retentionService.runOnce();

        assertUntouched(ev);
        assertThat(row(ev.id()).get("backup_verified_at")).isNull();
        assertThat(Files.exists(ARCHIVE_DIR.resolve(ev.key()))).isFalse();
        assertThat(audits(ev.id())).containsExactly("EVIDENCE_ARCHIVE_FAILED:REJECTED:STORAGE_ERROR");
    }

    @Test
    @DisplayName("6. Xóa bản online lỗi sau khi đã xác minh: còn backup_verified_at, chưa deleted_at; lần sau hoàn tất")
    void onlineDeleteFailureResumesNextRun() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        doThrow(new EvidenceStorageException("io")).when(onlineStorage).delete(anyString());

        retentionService.runOnce();

        assertUntouched(ev);
        assertThat(row(ev.id()).get("backup_verified_at")).isNotNull();
        assertThat(Files.readAllBytes(ARCHIVE_DIR.resolve(ev.key()))).isEqualTo(ev.content());

        org.mockito.Mockito.reset(onlineStorage);
        Timestamp verifiedAt = (Timestamp) row(ev.id()).get("backup_verified_at");
        retentionService.runOnce();

        assertArchived(ev);
        assertThat(row(ev.id()).get("backup_verified_at")).isEqualTo(verifiedAt);
    }

    @Test
    @DisplayName("7. Tiến trình dừng sau khi xóa online: lần sau thấy bản lưu trữ và hoàn tất")
    void resumesWhenOnlineAlreadyDeletedButArchived() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        Files.write(ARCHIVE_DIR.resolve(ev.key()), ev.content());
        Files.delete(ONLINE_DIR.resolve(ev.key()));

        retentionService.runOnce();

        assertArchived(ev);
    }

    @Test
    @DisplayName("8. Mất tệp online và không có bản lưu trữ: không đánh dấu xóa, audit ONLINE_FILE_MISSING")
    void missingOnlineWithoutArchiveIsReported() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        Files.delete(ONLINE_DIR.resolve(ev.key()));

        retentionService.runOnce();

        Map<String, Object> r = row(ev.id());
        assertThat(r.get("backup_verified_at")).isNull();
        assertThat(r.get("deleted_at")).isNull();
        assertThat(audits(ev.id())).containsExactly("EVIDENCE_ARCHIVE_FAILED:REJECTED:ONLINE_FILE_MISSING");
    }

    @Test
    @DisplayName("9. Chạy lại không đổi gì: deleted_at giữ nguyên, không thêm audit cho minh chứng")
    void secondRunIsNoOp() throws Exception {
        Stored ev = evidence(eventEndedDaysAgo(151));
        retentionService.runOnce();
        Map<String, Object> first = row(ev.id());

        retentionService.runOnce();

        assertThat(row(ev.id())).isEqualTo(first);
        assertThat(audits(ev.id())).containsExactly("EVIDENCE_ARCHIVED:SUCCESS:");
    }

    // ------------------------------------------------------------------ tệp mồ côi (A-QE42-03)

    @Test
    @DisplayName("10. Quét mồ côi: tệp cũ không có dòng DB -> lưu trữ rồi xóa; tệp mới, tệp của minh chứng còn hiệu lực giữ nguyên; tệp tạm cũ bị xóa")
    void orphanScan() throws Exception {
        FileTime old = FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS));
        byte[] orphanContent = EvidenceFileValidatorTest.createValidImage("png", 8, 8);
        Path oldOrphan = Files.write(ONLINE_DIR.resolve("ev_" + UUID.randomUUID() + ".png"), orphanContent);
        Files.setLastModifiedTime(oldOrphan, old);
        Path freshOrphan = Files.write(ONLINE_DIR.resolve("ev_" + UUID.randomUUID() + ".png"), orphanContent);
        Path oldTemp = Files.write(ONLINE_DIR.resolve(".tmp-123.part"), new byte[] {1});
        Files.setLastModifiedTime(oldTemp, old);
        Stored live = evidence(eventEndedDaysAgo(10));
        Files.setLastModifiedTime(ONLINE_DIR.resolve(live.key()), old);

        EvidenceRetentionService.RunResult result = retentionService.runOnce();

        assertThat(Files.exists(oldOrphan)).isFalse();
        assertThat(Files.readAllBytes(ARCHIVE_DIR.resolve(oldOrphan.getFileName()))).isEqualTo(orphanContent);
        assertThat(Files.exists(freshOrphan)).isTrue();
        assertThat(Files.exists(oldTemp)).isFalse();
        assertUntouched(live);
        assertThat(result.orphansArchived()).isEqualTo(1);
        assertThat(result.tempFilesRemoved()).isEqualTo(1);
    }

    @Test
    @DisplayName("11. Quét mồ côi: sao lưu lỗi thì giữ tệp online")
    void orphanKeptWhenBackupFails() throws Exception {
        Path orphan = Files.write(ONLINE_DIR.resolve("ev_" + UUID.randomUUID() + ".png"), new byte[] {9, 9});
        Files.setLastModifiedTime(orphan, FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS)));
        doThrow(new EvidenceStorageException("disk full")).when(archive)
                .put(eq(orphan.getFileName().toString()), org.mockito.ArgumentMatchers.any());

        EvidenceRetentionService.RunResult result = retentionService.runOnce();

        assertThat(Files.exists(orphan)).isTrue();
        assertThat(result.orphanFailures()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("12. Kho lưu trữ không được trùng hoặc nằm trong thư mục online")
    void archiveMustBeSeparateFromOnline() {
        assertThatThrownBy(() -> new LocalFsEvidenceArchive(ONLINE_DIR.toString(), ONLINE_DIR.toString()))
                .isInstanceOf(EvidenceStorageException.class);
        assertThatThrownBy(() -> new LocalFsEvidenceArchive(ONLINE_DIR.resolve("archive").toString(), ONLINE_DIR.toString()))
                .isInstanceOf(EvidenceStorageException.class);
    }
}
