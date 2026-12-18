package vn.edu.qnu.events.importer.export;

import org.springframework.http.MediaType;

import java.util.Locale;
import java.util.Optional;

/**
 * Supported export file formats for event attendance reconciliation (UC027 / QE-63).
 */
public enum ExportFormat {

    CSV("csv", MediaType.parseMediaType("text/csv;charset=UTF-8")),
    XLSX("xlsx", MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    ));

    private final String extension;
    private final MediaType mediaType;

    ExportFormat(String extension, MediaType mediaType) {
        this.extension = extension;
        this.mediaType = mediaType;
    }

    public String extension() {
        return extension;
    }

    public MediaType mediaType() {
        return mediaType;
    }

    /**
     * Parses a query format string; omitted ({@code null}) defaults to {@link #CSV},
     * whereas blank or unsupported values return {@link Optional#empty()}.
     */
    public static Optional<ExportFormat> parseOptional(String raw) {
        if (raw == null) {
            return Optional.of(CSV);
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("csv".equals(normalized)) {
            return Optional.of(CSV);
        }
        if ("xlsx".equals(normalized)) {
            return Optional.of(XLSX);
        }
        return Optional.empty();
    }
}
