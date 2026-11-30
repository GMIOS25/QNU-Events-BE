package vn.edu.qnu.events.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("dev")
class V2SchemaValidationIT {

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private DataSource dataSource;

    @AfterEach
    void cleanUp() {
        jdbcClient.sql("DELETE FROM appeals WHERE reason LIKE 'V2 schema test%'").update();
        jdbcClient.sql("DELETE FROM event_pools WHERE scope_ref = 'V2_TEST_POOL'").update();
        jdbcClient.sql("DELETE FROM event_audience WHERE event_id IN (SELECT id FROM events WHERE location = 'V2 Test Hall')").update();
        jdbcClient.sql("DELETE FROM events WHERE location = 'V2 Test Hall'").update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'v2_test_%')").update();
        jdbcClient.sql("DELETE FROM app_user WHERE login_id LIKE 'v2_test_%'").update();
    }

    @Test
    @DisplayName("V2: Toàn bộ bảng mới Sprint 2-3 phải tồn tại và KHÔNG dựng system_settings")
    void allV2TablesExistAndSystemSettingsAbsent() {
        List<String> expectedTables = List.of(
                "org_department", "org_specialization", "intake_program",
                "credential_tokens", "student_profile",
                "bcs_class_assignment", "advisor_class_assignment",
                "activity_category", "event_pools", "attendance_evidences",
                "appeals", "student_restrictions", "notifications", "outbox_events"
        );

        List<String> actualTables = jdbcClient.sql("""
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                """)
                .query(String.class)
                .list();

        assertThat(actualTables).containsAll(expectedTables);
        assertThat(actualTables).doesNotContain("system_settings", "system_setting");
    }

    @Test
    @DisplayName("V2: Bảng activity_category seed đúng 08 danh mục chuẩn khớp FE COMMON_ACTIVITY_TYPES")
    void activityCategorySeededWithEightStandardCategories() {
        List<String> activeCodes = jdbcClient.sql("""
                SELECT code
                FROM activity_category
                WHERE is_active = true
                ORDER BY code
                """)
                .query(String.class)
                .list();

        assertThat(activeCodes).containsExactlyInAnyOrder(
                "SCIENCE_SEMINAR",
                "ACADEMIC_SEMINAR",
                "WORKSHOP",
                "VOLUNTEER",
                "YOUTH_UNION",
                "CULTURE_ARTS",
                "SPORTS",
                "SCIENTIFIC_RESEARCH"
        );

        Integer nonFivePoints = jdbcClient.sql("""
                SELECT count(*)
                FROM activity_category
                WHERE default_points <> 5
                """)
                .query(Integer.class)
                .single();
        assertThat(nonFivePoints).isZero();
    }

    @Test
    @DisplayName("V2: Cột events.title mở lên varchar(255) và lưu được qua JPA EventRepository")
    void eventsTitleExpandedTo255AndAcceptedByJpa() {
        Integer maxLen = jdbcClient.sql("""
                SELECT character_maximum_length
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'events' AND column_name = 'title'
                """)
                .query(Integer.class)
                .single();
        assertThat(maxLen).isEqualTo(255);

        UUID ownerId = jdbcClient.sql("SELECT id FROM app_user WHERE login_id = 'owner01'")
                .query(UUID.class)
                .single();
        UUID classId = jdbcClient.sql("SELECT id FROM org_class LIMIT 1")
                .query(UUID.class)
                .single();

        String title255 = "T".repeat(255);
        Instant now = Instant.now().plus(1, ChronoUnit.DAYS);
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title255,
                "V2 255 title check",
                "V2 Test Hall",
                now,
                now.plus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS),
                now,
                now.plus(2, ChronoUnit.HOURS),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                50,
                "WORKSHOP",
                5,
                Set.of(classId)
        );
        Event saved = eventRepository.saveAndFlush(event);
        assertThat(saved.getTitle()).hasSize(255);
    }

    @Test
    @DisplayName("V2: Vai trò CVHT, assigned_role trên appeals, attendance_manual_state và ràng buộc pool hoạt động")
    void v2RoleAndCheckConstraintsEnforced() {
        UUID userId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO app_user (id, login_id, password_hash, full_name, status)
                VALUES (:id, :login, '$2a$12$dummyhashvalue12345678901234567890123456789012345678', 'CVHT Test', 'ACTIVE')
                """)
                .param("id", userId)
                .param("login", "v2_test_cvht_" + userId.toString().substring(0, 8))
                .update();

        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, 'CVHT')")
                .param("id", userId)
                .update();

        assertThatThrownBy(() -> jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, 'UNKNOWN_ROLE')")
                .param("id", userId)
                .update())
                .isInstanceOf(DataAccessException.class);

        UUID ownerId = jdbcClient.sql("SELECT id FROM app_user WHERE login_id = 'owner01'")
                .query(UUID.class)
                .single();
        UUID studentId = jdbcClient.sql("SELECT id FROM app_user WHERE login_id = 'sv001'")
                .query(UUID.class)
                .single();
        UUID eventId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO events (
                    id, owner_id, title, location, start_at, end_at, registration_deadline,
                    attendance_open_at, attendance_close_at, quota_total, activity_type
                ) VALUES (
                    :id, :ownerId, 'V2 Constraint Event', 'V2 Test Hall',
                    now() + interval '1 day', now() + interval '2 days', now() + interval '1 day',
                    now() + interval '1 day', now() + interval '2 days', 10, 'WORKSHOP'
                )
                """)
                .param("id", eventId)
                .param("ownerId", ownerId)
                .update();

        String manualState = jdbcClient.sql("SELECT attendance_manual_state FROM events WHERE id = :id")
                .param("id", eventId)
                .query(String.class)
                .single();
        assertThat(manualState).isEqualTo("AUTO");

        assertThatThrownBy(() -> jdbcClient.sql("""
                INSERT INTO event_pools (event_id, scope_type, scope_ref, capacity, priority, allow_overflow, is_mandatory)
                VALUES (:eid, 'LOP', 'V2_TEST_POOL', 5, 1, true, true)
                """)
                .param("eid", eventId)
                .update())
                .isInstanceOf(DataAccessException.class);

        jdbcClient.sql("""
                INSERT INTO appeals (
                    event_id, student_id, round, assigned_role, category, status, reason, t0_anchor_at, deadline_at
                ) VALUES (
                    :eid, :sid, 1, 'EVENT_OWNER', 'NO_SHOW_WAIVER', 'PENDING', 'V2 schema test direct waiver',
                    now(), now() + interval '5 days'
                )
                """)
                .param("eid", eventId)
                .param("sid", studentId)
                .update();

        assertThatThrownBy(() -> jdbcClient.sql("""
                INSERT INTO appeals (
                    event_id, student_id, round, assigned_role, category, status, reason, t0_anchor_at, deadline_at
                ) VALUES (
                    :eid, :sid, 2, 'BCS_INVALID', 'OTHER', 'PENDING', 'V2 schema test bad role',
                    now(), now() + interval '5 days'
                )
                """)
                .param("eid", eventId)
                .param("sid", studentId)
                .update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("V2: Clean empty PostgreSQL schema migrates V1 + V2 cleanly from scratch")
    void cleanEmptySchemaMigratesV1AndV2FromScratch() {
        String cleanSchema = "v2_clean_verify_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            var result = Flyway.configure()
                    .dataSource(dataSource)
                    .schemas(cleanSchema)
                    .defaultSchema(cleanSchema)
                    .createSchemas(true)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();

            assertThat(result.migrationsExecuted).isEqualTo(2);
            Integer seededCategories = jdbcClient.sql("SELECT count(*) FROM " + cleanSchema + ".activity_category")
                    .query(Integer.class)
                    .single();
            assertThat(seededCategories).isEqualTo(8);
        } finally {
            jdbcClient.sql("DROP SCHEMA IF EXISTS " + cleanSchema + " CASCADE").update();
        }
    }
}
