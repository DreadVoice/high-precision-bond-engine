package com.yubi.bondengine.io;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal, strict CSV reader.
 *
 * <p>Columns are addressed by header name, never by position. The challenge
 * runs the engine against out-of-sample files, and a loader that silently
 * depends on column order is a loader that silently misprices a portfolio
 * when someone reorders a spreadsheet. Unknown columns are ignored; missing
 * required columns fail immediately with the file, line and column named.
 *
 * <p>Quoted fields are honoured, with {@code ""} as the escape for a literal
 * quote, so a name containing a comma no longer shifts every column after it
 * and misattributes the parse error to whichever column the shift landed on.
 * A quote left open at the end of a line is an error naming that line, rather
 * than a field that silently swallows the rest of the row: fields spanning a
 * line break are not supported, so an unterminated quote is always a mistake.
 *
 * <p>Raggedness is tolerated in the direction that cannot change a value and
 * refused in the direction that can. A row with fewer cells than the header
 * is read as though the absent ones were empty, because that is exactly what
 * they mean when columns are addressed by name: anything genuinely needed is
 * still reported by {@code string} and {@code number} as a missing required
 * column, named. Trailing commas, which Excel and pandas both emit, and
 * trailing blank columns in the header are therefore harmless. A row with
 * more non-empty cells than the header has columns nobody can address, which
 * means the data has shifted, and that is refused.
 *
 * <p>An earlier revision required exact equality in both directions, which
 * rejected a single trailing comma anywhere in a file while guarding a case
 * that was never unsafe.
 *
 * <p>A UTF-8 byte-order mark is stripped. Excel writes one by default, and
 * left in place it binds to the first header name, so {@code id} stops
 * matching and every row fails for a column that is plainly present.
 */
final class CsvTable {

    private final Path source;
    private final Map<String, Integer> columns;
    private final List<String[]> rows;
    private final List<Integer> lineNumbers;

    private CsvTable(Path source, Map<String, Integer> columns, List<String[]> rows, List<Integer> lineNumbers) {
        this.source = source;
        this.columns = columns;
        this.rows = rows;
        this.lineNumbers = lineNumbers;
    }

    static CsvTable read(Path path) {
        List<String> lines;
        try {
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + path, e);
        }

        if (!lines.isEmpty() && lines.get(0).startsWith("\uFEFF")) {
            lines.set(0, lines.get(0).substring(1));
        }

        Map<String, Integer> columns = null;
        int headerWidth = 0;
        List<String[]> rows = new ArrayList<>();
        List<Integer> lineNumbers = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i).trim();
            if (raw.isEmpty() || raw.startsWith("#")) {
                continue;
            }
            String[] cells = split(path, i + 1, raw);
            if (columns == null) {
                headerWidth = widthIgnoringTrailingBlanks(cells);
                columns = new HashMap<>();
                for (int c = 0; c < headerWidth; c++) {
                    columns.put(normalise(cells[c]), c);
                }
                continue;
            }
            if (widthIgnoringTrailingBlanks(cells) > headerWidth) {
                throw new IllegalArgumentException(path.getFileName() + ":" + (i + 1)
                        + ": row carries " + widthIgnoringTrailingBlanks(cells) + " values but the header"
                        + " names only " + headerWidth + " columns, so the surplus belongs to no column;"
                        + " this usually means a comma inside an unquoted field has shifted the row");
            }
            rows.add(cells);
            lineNumbers.add(i + 1);
        }

        if (columns == null) {
            throw new IllegalArgumentException(path + ": file contains no header row");
        }
        return new CsvTable(path, Map.copyOf(columns), List.copyOf(rows), List.copyOf(lineNumbers));
    }

    private static int widthIgnoringTrailingBlanks(String[] cells) {
        int width = cells.length;
        while (width > 0 && cells[width - 1].isEmpty()) {
            width--;
        }
        return width;
    }

    private static String[] split(Path path, int lineNumber, String line) {
        List<String> parts = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch != '"') {
                    cell.append(ch);
                } else if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (ch == '"' && cell.toString().isBlank()) {
                cell.setLength(0);
                quoted = true;
            } else if (ch == ',') {
                parts.add(cell.toString().trim());
                cell.setLength(0);
            } else {
                cell.append(ch);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException(path.getFileName() + ":" + lineNumber
                    + ": a quoted field is never closed; a field cannot span a line break, so the"
                    + " rest of this row would otherwise be read as a single value");
        }
        parts.add(cell.toString().trim());
        return parts.toArray(new String[0]);
    }

    private static String normalise(String header) {
        return header.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    int rowCount() {
        return rows.size();
    }

    Row row(int index) {
        return new Row(index);
    }

    final class Row {
        private final int index;

        private Row(int index) {
            this.index = index;
        }

        private String rawOrNull(String column) {
            Integer c = columns.get(normalise(column));
            if (c == null) {
                return null;
            }
            String[] cells = rows.get(index);
            if (c >= cells.length) {
                return null;

            }
            String v = cells[c];
            return v.isEmpty() ? null : v;
        }

        String string(String column) {
            String v = rawOrNull(column);
            if (v == null) {
                throw new IllegalArgumentException(location() + ": required column '" + column + "' is missing or empty");
            }
            return v;
        }

        String stringOr(String column, String fallback) {
            String v = rawOrNull(column);
            return v == null ? fallback : v;
        }

        double number(String column) {
            String v = string(column);
            try {
                double d = Double.parseDouble(v);
                if (!Double.isFinite(d)) {
                    throw new NumberFormatException(v);
                }
                return d;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        location() + ": column '" + column + "' is not a finite number: '" + v + "'");
            }
        }

        LocalDate date(String column) {
            String v = string(column);
            return parseDate(column, v);
        }

        LocalDate dateOrNull(String column) {
            String v = rawOrNull(column);
            return v == null ? null : parseDate(column, v);
        }

        boolean booleanOr(String column, boolean fallback) {
            String v = rawOrNull(column);
            if (v == null) {
                return fallback;
            }
            return switch (v.toLowerCase(Locale.ROOT)) {
                case "true", "yes", "y", "1" -> true;
                case "false", "no", "n", "0" -> false;
                default -> throw new IllegalArgumentException(
                        location() + ": column '" + column + "' is not a boolean: '" + v + "'");
            };
        }

        private LocalDate parseDate(String column, String value) {
            try {
                return LocalDate.parse(value);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        location() + ": column '" + column + "' is not an ISO-8601 date (YYYY-MM-DD): '" + value + "'");
            }
        }

        String location() {
            return source.getFileName() + ":" + lineNumbers.get(index);
        }

        String located(String message) {
            String prefix = location();
            String text = message == null ? "" : message;
            return text.startsWith(prefix) ? text : prefix + ": " + text;
        }
    }
}
