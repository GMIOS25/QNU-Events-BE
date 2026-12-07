package vn.edu.qnu.events.importer;

import vn.edu.qnu.events.importer.ImportReport.ImportRowError;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shared 2-pass hierarchy cycle-detection and dependent failure-cascade resolver across
 * self-referential academic catalogs ({@code org_department} and {@code org_specialization}).
 */
final class CatalogHierarchySupport {

    private CatalogHierarchySupport() {
    }

    record HierarchyNode(
            int rowNumber,
            String identifier,
            UUID id,
            UUID resolvedParentId,
            String parentField,
            String parentRejectedValue
    ) {
    }

    record CycleCascadeResult(
            Set<Integer> failedRowNumbers,
            List<ImportRowError> errors
    ) {
    }

    static CycleCascadeResult detectCyclesAndCascade(
            List<HierarchyNode> nodes,
            Map<UUID, UUID> dbParentById,
            Set<UUID> dbIds
    ) {
        Map<UUID, UUID> effectiveParent = new HashMap<>(dbParentById);
        Set<UUID> availableIds = new HashSet<>(dbIds);
        for (HierarchyNode node : nodes) {
            effectiveParent.put(node.id(), node.resolvedParentId());
            availableIds.add(node.id());
        }

        Set<Integer> failedRowNumbers = new HashSet<>();
        List<ImportRowError> errors = new ArrayList<>();

        // Step 1: Detect self-cycles and multi-hop cycles across file + DB
        for (HierarchyNode node : nodes) {
            UUID parentId = node.resolvedParentId();
            if (parentId == null) {
                continue;
            }
            if (isMemberOfCycle(node.id(), parentId, effectiveParent)) {
                failedRowNumbers.add(node.rowNumber());
                errors.add(CatalogImportSupport.rowError(
                        node.rowNumber(),
                        node.identifier(),
                        node.parentField(),
                        ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE,
                        node.parentRejectedValue(),
                        "Quan hệ đơn vị/ngành cha của '" + node.identifier() + "' tạo thành vòng lặp phân cấp."
                ));
                if (!dbIds.contains(node.id())) {
                    availableIds.remove(node.id());
                }
            }
        }

        // Step 2: Cascade ROW_PARENT_NOT_FOUND to dependents of failed/cyclic parents
        boolean changed;
        do {
            changed = false;
            for (HierarchyNode node : nodes) {
                if (failedRowNumbers.contains(node.rowNumber())) {
                    continue;
                }
                UUID parentId = node.resolvedParentId();
                if (parentId != null && !availableIds.contains(parentId)) {
                    failedRowNumbers.add(node.rowNumber());
                    errors.add(CatalogImportSupport.rowError(
                            node.rowNumber(),
                            node.identifier(),
                            node.parentField(),
                            ImportErrorCode.ROW_PARENT_NOT_FOUND,
                            node.parentRejectedValue(),
                            "Đơn vị/ngành cha '" + node.parentRejectedValue()
                                    + "' không tồn tại hoặc không hợp lệ."
                    ));
                    if (!dbIds.contains(node.id())) {
                        availableIds.remove(node.id());
                    }
                    changed = true;
                }
            }
        } while (changed);

        return new CycleCascadeResult(Set.copyOf(failedRowNumbers), List.copyOf(errors));
    }

    private static boolean isMemberOfCycle(UUID startId, UUID initialParent, Map<UUID, UUID> effectiveParent) {
        Set<UUID> visited = new HashSet<>();
        UUID current = initialParent;
        while (current != null) {
            if (current.equals(startId)) {
                return true;
            }
            if (!visited.add(current)) {
                // Reached an upstream cycle that does not contain startId; cascade step handles it if needed.
                return false;
            }
            current = effectiveParent.get(current);
        }
        return false;
    }
}
