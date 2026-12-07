package vn.edu.qnu.events.importer;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable DB reference snapshot preloaded once per catalog import batch to power 2-pass
 * validation, conflict checks, hierarchy protection, and idempotent diffing without N+1 queries.
 */
public record AcademicCatalogReferenceData(
        Map<UUID, DeptRef> departmentsById,
        Map<String, DeptRef> departmentsByCode,
        Map<String, DeptRef> departmentsByNormalizedName,
        Map<UUID, SpecRef> specializationsById,
        Map<String, SpecRef> specializationsByCode,
        Map<UUID, IntakeProgramRef> intakeProgramsById,
        Map<String, IntakeProgramRef> intakeProgramsByCode,
        Map<UUID, ClassRef> classesById,
        Map<String, ClassRef> classesByNormalizedCode,
        Map<String, ClassRef> classesByNormalizedName,
        Set<UUID> specializationIdsInUse,
        Set<UUID> classIdsInUse
) {
    public AcademicCatalogReferenceData {
        departmentsById = departmentsById != null ? Collections.unmodifiableMap(departmentsById) : Map.of();
        departmentsByCode = departmentsByCode != null ? Collections.unmodifiableMap(departmentsByCode) : Map.of();
        departmentsByNormalizedName = departmentsByNormalizedName != null
                ? Collections.unmodifiableMap(departmentsByNormalizedName) : Map.of();
        specializationsById = specializationsById != null ? Collections.unmodifiableMap(specializationsById) : Map.of();
        specializationsByCode = specializationsByCode != null
                ? Collections.unmodifiableMap(specializationsByCode) : Map.of();
        intakeProgramsById = intakeProgramsById != null ? Collections.unmodifiableMap(intakeProgramsById) : Map.of();
        intakeProgramsByCode = intakeProgramsByCode != null
                ? Collections.unmodifiableMap(intakeProgramsByCode) : Map.of();
        classesById = classesById != null ? Collections.unmodifiableMap(classesById) : Map.of();
        classesByNormalizedCode = classesByNormalizedCode != null
                ? Collections.unmodifiableMap(classesByNormalizedCode) : Map.of();
        classesByNormalizedName = classesByNormalizedName != null
                ? Collections.unmodifiableMap(classesByNormalizedName) : Map.of();
        specializationIdsInUse = specializationIdsInUse != null
                ? Collections.unmodifiableSet(specializationIdsInUse) : Set.of();
        classIdsInUse = classIdsInUse != null ? Collections.unmodifiableSet(classIdsInUse) : Set.of();
    }

    public static AcademicCatalogReferenceData empty() {
        return new AcademicCatalogReferenceData(
                Map.of(), Map.of(), Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(),
                Set.of(), Set.of()
        );
    }

    public record DeptRef(
            UUID id,
            String code,
            String name,
            String rawName,
            UUID parentId,
            boolean isAcademicFaculty
    ) {
    }

    public record SpecRef(
            UUID id,
            String code,
            String name,
            String abbreviation,
            String englishName,
            UUID departmentId,
            UUID parentId,
            UUID externalGroupId,
            boolean isActive
    ) {
    }

    public record IntakeProgramRef(
            UUID id,
            String code,
            String name,
            short intakeNo,
            short startYear,
            String programLevelCode,
            String trainingModeCode,
            UUID departmentId,
            UUID specializationId
    ) {
    }

    public record ClassRef(
            UUID id,
            String code,
            String name,
            String facultyName,
            Short cohortYear,
            UUID departmentId,
            UUID specializationId
    ) {
    }
}
