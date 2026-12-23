package vn.edu.qnu.events.security;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.core.annotation.AnnotatedElementUtils;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * QE-164 (QE-49, NFR-SEC): mọi kiểu dữ liệu trả về từ {@code @RestController} không được chứa trường nhạy cảm.
 *
 * <p>Test duyệt kiểu trả về của mọi handler method (bóc {@code ResponseEntity}, {@code Page}, {@code List},
 * {@code Set}…) rồi đệ quy vào các record lồng nhau. Controller hoặc DTO mới thêm sau này được kiểm tự động.
 */
class SensitiveDataExposureTest {

    private static final String BASE_PACKAGE = "vn.edu.qnu.events";

    /**
     * Tên trường cấm (so khớp sau khi bỏ {@code _} và viết thường): mật khẩu/token phiên, định danh Google,
     * PII cá nhân (email cá nhân, CCCD, ngày sinh, SĐT, địa chỉ), đường dẫn lưu trữ minh chứng, body thô của
     * idempotency và tọa độ GPS của sinh viên.
     */
    private static final Set<String> FORBIDDEN_FIELD_NAMES = Set.of(
            "password", "passwordhash", "refreshtoken", "refreshtokenhash", "tokenhash",
            "googlesub", "personalemail", "idcard", "citizenid", "birthdate", "dateofbirth",
            "phone", "phonenumber", "address", "storagekey", "storagepath", "filepath",
            "responsebody", "studentlat", "studentlng", "latitude", "longitude");

    /**
     * Trường {@code Map} không kiểm được bằng kiểu. Chỉ cho phép các trường đã rà nội dung (xem
     * docs/security/sprint2-dto-pii-review.md); thêm trường Map mới vào response phải rà lại và cập nhật danh sách này.
     */
    private static final Set<String> REVIEWED_OPAQUE_MAP_FIELDS = Set.of(
            "ApiError.details",
            "NotificationResponse.payload",
            // QE-207: che khóa nhạy cảm trong AuditLogQueryService.redact (A-AUD-04)
            "AuditLogItem.details");

    /**
     * Endpoint điểm danh trả {@code ResponseEntity<String>} (body JSON lưu sẵn để replay idempotency), nên không suy
     * được kiểu từ chữ ký method. Đây là các kiểu {@code AttendanceService} tuần tự hóa vào body đó.
     */
    private static final List<Class<?>> SERIALIZED_STRING_BODY_TYPES = List.of(
            vn.edu.qnu.events.attendance.CheckInResponse.class,
            vn.edu.qnu.events.attendance.GpsCheckInResponse.class,
            vn.edu.qnu.events.attendance.EvidenceCheckInResponse.class,
            vn.edu.qnu.events.attendance.ProxyEvidenceCheckInResponse.class);

    private static final Set<Class<?>> RESPONSE_TYPES = new LinkedHashSet<>();
    private static final Set<String> OPAQUE_MAP_FIELDS = new TreeSet<>();

    @BeforeAll
    static void collectResponseTypes() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(org.springframework.web.bind.annotation.RestControllerAdvice.class));
        for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> controller = Class.forName(definition.getBeanClassName());
            for (Method method : controller.getDeclaredMethods()) {
                boolean handler = AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)
                        || AnnotatedElementUtils.hasAnnotation(method,
                        org.springframework.web.bind.annotation.ExceptionHandler.class);
                if (handler) {
                    walk(method.getGenericReturnType(), null);
                }
            }
        }
        SERIALIZED_STRING_BODY_TYPES.forEach(type -> walk(type, null));
    }

    private static void walk(Type type, String owner) {
        if (type instanceof ParameterizedType parameterized) {
            Class<?> raw = (Class<?>) parameterized.getRawType();
            if (Map.class.isAssignableFrom(raw)) {
                if (owner != null) {
                    OPAQUE_MAP_FIELDS.add(owner);
                }
                return;
            }
            // ResponseEntity<T>, Page<T>, List<T>, Set<T>, Optional<T>…: chỉ nội dung T mới ra JSON.
            for (Type argument : parameterized.getActualTypeArguments()) {
                walk(argument, owner);
            }
            return;
        }
        if (type instanceof WildcardType wildcard) {
            for (Type bound : wildcard.getUpperBounds()) {
                walk(bound, owner);
            }
            return;
        }
        if (!(type instanceof Class<?> clazz)) {
            return;
        }
        if (Map.class.isAssignableFrom(clazz)) {
            if (owner != null) {
                OPAQUE_MAP_FIELDS.add(owner);
            }
            return;
        }
        if (clazz.isArray()) {
            walk(clazz.getComponentType(), owner);
            return;
        }
        if (!clazz.getName().startsWith(BASE_PACKAGE) || !RESPONSE_TYPES.add(clazz)) {
            return;
        }
        if (clazz.isRecord()) {
            for (RecordComponent component : clazz.getRecordComponents()) {
                walk(component.getGenericType(), clazz.getSimpleName() + "." + component.getName());
            }
        }
    }

    private static String normalize(String name) {
        return name.replace("_", "").toLowerCase(Locale.ROOT);
    }

    @Test
    @DisplayName("Quét được các DTO trả về chính (bảo đảm bộ quét không âm thầm bỏ sót)")
    void scannerFindsKnownResponseTypes() {
        List<String> names = RESPONSE_TYPES.stream().map(Class::getSimpleName).toList();
        assertThat(names).contains(
                "ApiError", "LoginResponse", "UserInfo", "EventDetail", "EventSummary", "EventPoolResponse",
                "AppealDto", "AppealStudent", "HistoryItem", "EvidenceReviewItem", "MyAttendanceResponse",
                "ImportReport", "ImportRowError", "NotificationResponse", "ClassAssignmentResponse",
                "RegistrationResponse", "ClassResponse", "GpsCheckInResponse", "ProxyEvidenceCheckInResponse");
    }

    @Test
    @DisplayName("Không DTO trả về nào có trường nhạy cảm (mật khẩu, token, google_sub, PII cá nhân, storage, GPS SV)")
    void noResponseTypeExposesSensitiveFields() {
        List<String> violations = new ArrayList<>();
        for (Class<?> type : RESPONSE_TYPES) {
            Collection<String> fields = type.isRecord()
                    ? java.util.Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList()
                    : java.util.Arrays.stream(type.getDeclaredFields())
                    .filter(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers()))
                    .map(java.lang.reflect.Field::getName).toList();
            for (String field : fields) {
                if (FORBIDDEN_FIELD_NAMES.contains(normalize(field))) {
                    violations.add(type.getName() + "." + field);
                }
            }
        }
        assertThat(violations).as("Trường nhạy cảm trong response DTO").isEmpty();
    }

    @Test
    @DisplayName("Không controller nào trả thẳng JPA entity")
    void noControllerReturnsJpaEntity() {
        List<String> entities = RESPONSE_TYPES.stream()
                .filter(type -> type.isAnnotationPresent(jakarta.persistence.Entity.class))
                .map(Class::getName)
                .toList();
        assertThat(entities).isEmpty();
    }

    @Test
    @DisplayName("Trường Map tự do trong response chỉ gồm các trường đã rà nội dung")
    void opaqueMapFieldsAreReviewed() {
        assertThat(OPAQUE_MAP_FIELDS).containsExactlyInAnyOrderElementsOf(REVIEWED_OPAQUE_MAP_FIELDS);
    }
}
