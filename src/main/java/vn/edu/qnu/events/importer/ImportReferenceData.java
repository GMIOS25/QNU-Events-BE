package vn.edu.qnu.events.importer;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Preloaded lookup snapshot of classes, specializations, intake programs, and existing student accounts
 * used by {@link StudentRowValidator} to validate import batches without N+1 queries.
 */
public record ImportReferenceData(
        Map<UUID, ClassRef> classesById,
        Map<String, ClassRef> classesByNormalizedCode,
        Map<String, ClassRef> classesByNormalizedName,
        Map<UUID, SpecRef> specializationsById,
        Set<IntakeProgramKey> intakeProgramKeys,
        Map<String, ExistingStudentRef> existingByStudentCode,
        Map<String, ExistingLoginRef> existingByLoginId,
        Map<String, UUID> userIdByLowerEmail
) {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    public ImportReferenceData {
        classesById = classesById != null ? Collections.unmodifiableMap(classesById) : Map.of();
        classesByNormalizedCode = classesByNormalizedCode != null ? Collections.unmodifiableMap(classesByNormalizedCode) : Map.of();
        classesByNormalizedName = classesByNormalizedName != null ? Collections.unmodifiableMap(classesByNormalizedName) : Map.of();
        specializationsById = specializationsById != null ? Collections.unmodifiableMap(specializationsById) : Map.of();
        intakeProgramKeys = intakeProgramKeys != null ? Collections.unmodifiableSet(intakeProgramKeys) : Set.of();
        existingByStudentCode = existingByStudentCode != null ? Collections.unmodifiableMap(existingByStudentCode) : Map.of();
        existingByLoginId = existingByLoginId != null ? Collections.unmodifiableMap(existingByLoginId) : Map.of();
        userIdByLowerEmail = userIdByLowerEmail != null ? Collections.unmodifiableMap(userIdByLowerEmail) : Map.of();
    }

    /**
     * Normalizes lookup keys using Unicode NFC, trimming, whitespace collapsing, and root lowercasing.
     */
    public static String normalizeLookupKey(String value) {
        if (value == null) {
            return "";
        }
        String nfc = Normalizer.normalize(value, Normalizer.Form.NFC).trim();
        return WHITESPACE.matcher(nfc).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    public boolean hasAnyIntakePrograms() {
        return intakeProgramKeys != null && !intakeProgramKeys.isEmpty();
    }

    public record ClassRef(
            UUID id,
            String code,
            String name,
            String facultyName,
            Short cohortYear,
            UUID departmentId,
            String departmentCode,
            String departmentName,
            UUID specializationId,
            String specializationCode,
            String parentSpecializationCode
    ) {
    }

    public record SpecRef(
            UUID id,
            String code,
            UUID parentId,
            String parentCode
    ) {
    }

    public record IntakeProgramKey(
            short intakeNo,
            UUID specializationId
    ) {
    }

    public record ExistingStudentRef(
            UUID userId,
            String loginId,
            String studentCode,
            String fullName,
            UUID classId,
            String status,
            String email,
            boolean hasGoogleSub,
            boolean hasProfileRow,
            String personalEmail,
            LocalDate birthDate,
            String gender,
            String idCard,
            Short studyStatusCode,
            Short intakeNo,
            String specializationCode,
            String departmentCode
    ) {
    }

    public record ExistingLoginRef(
            UUID userId,
            String loginId,
            String studentCode
    ) {
    }
}
