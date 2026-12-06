package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Represents a single physical data row extracted from a CSV or XLSX file prior to trimming.
 */
public record ParsedRow(int rowNumber, List<String> rawValues) {

    public ParsedRow {
        if (rowNumber < 1) {
            throw new IllegalArgumentException("rowNumber must be >= 1");
        }
        rawValues = rawValues == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(rawValues));
    }
}
