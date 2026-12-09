package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Parsed tabular dataset from an uploaded CSV or XLSX file, holding raw header names and data rows.
 */
public record ParsedTable(String fileName, List<String> headers, List<ParsedRow> rows) {

    public ParsedTable {
        headers = headers == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(headers));
        rows = rows == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(rows));
    }
}
