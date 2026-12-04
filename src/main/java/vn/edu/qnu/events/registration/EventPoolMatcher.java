package vn.edu.qnu.events.registration;

import java.util.Locale;
import java.util.UUID;

final class EventPoolMatcher {

    private EventPoolMatcher() {
    }

    record StudentScopeProfile(
            UUID classId,
            String classCode,
            String facultyName,
            Short cohortYear,
            String departmentCode,
            String departmentName,
            Short profileIntakeNo,
            String profileDepartmentCode
    ) {
    }

    static boolean matches(RegistrationAllocationStore.EventPoolRow pool, StudentScopeProfile profile) {
        if (pool == null || pool.scopeType() == null || profile == null) {
            return false;
        }

        String type = pool.scopeType().trim().toUpperCase(Locale.ROOT);
        String ref = pool.scopeRef() == null ? "" : pool.scopeRef().trim();

        return switch (type) {
            case "ALL" -> true;
            case "LOP" -> !ref.isEmpty() && (
                    equalsIgnoreCaseTrim(ref, profile.classCode())
                            || (profile.classId() != null && ref.equalsIgnoreCase(profile.classId().toString()))
            );
            case "KHOA" -> !ref.isEmpty() && (
                    equalsIgnoreCaseTrim(ref, profile.departmentCode())
                            || equalsIgnoreCaseTrim(ref, profile.departmentName())
                            || equalsIgnoreCaseTrim(ref, profile.facultyName())
                            || equalsIgnoreCaseTrim(ref, profile.profileDepartmentCode())
            );
            case "KHOI" -> matchesCohort(ref, profile);
            default -> false;
        };
    }

    private static boolean matchesCohort(String ref, StudentScopeProfile profile) {
        if (ref.isEmpty()) {
            return false;
        }
        String normalizedRef = stripLeadingK(ref);
        if (normalizedRef.isEmpty()) {
            return false;
        }
        return matchesShort(normalizedRef, profile.cohortYear())
                || matchesShort(normalizedRef, profile.profileIntakeNo());
    }

    private static String stripLeadingK(String value) {
        if (value.length() > 1 && (value.charAt(0) == 'K' || value.charAt(0) == 'k')) {
            return value.substring(1).trim();
        }
        return value;
    }

    private static boolean matchesShort(String normalizedRef, Short numberValue) {
        return numberValue != null && normalizedRef.equalsIgnoreCase(String.valueOf(numberValue));
    }

    private static boolean equalsIgnoreCaseTrim(String a, String b) {
        return b != null && !b.isBlank() && a.equalsIgnoreCase(b.trim());
    }
}
