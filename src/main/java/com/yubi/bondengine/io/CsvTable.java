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

        Map<String, Integer> columns = null;
        List<String[]> rows = new ArrayList<>();
        List<Integer> lineNumbers = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i).trim();
            if (raw.isEmpty() || raw.startsWith("#")) {
                continue;
            }
            String[] cells = split(raw);
            if (columns == null) {
                columns = new HashMap<>();
                for (int c = 0; c < cells.length; c++) {
                    columns.put(normalise(cells[c]), c);
                }
                continue;
            }
            rows.add(cells);
            lineNumbers.add(i + 1);
        }

        if (columns == null) {
            throw new IllegalArgumentException(path + ": file contains no header row");
        }
        return new CsvTable(path, Map.copyOf(columns), List.copyOf(rows), List.copyOf(lineNumbers));
    }

    private static String[] split(String line) {
        String[] parts = line.split(",", -1);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
        }
        return parts;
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
