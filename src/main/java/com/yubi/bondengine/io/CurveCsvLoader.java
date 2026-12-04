package com.yubi.bondengine.io;

import com.yubi.bondengine.curves.ZeroCurve;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads zero-rate curves from CSV, one curve per currency.
 *
 * <p>Required columns are currency, tenor_years and yield_pct. The date
 * column is required too but is not used to build the curve: it is read so
 * that the loader can refuse a curve stitched together from quotes observed
 * too far apart. Published curve files genuinely mix observation dates, as
 * the US Treasury constant-maturity series does when one tenor settles a day
 * later than another, so a day or two of spread is tolerated and a month is
 * not. A curve is a snapshot of one moment or it is not a curve.
 *
 * <p>yield_pct is in percent, as published: the 5-year G-Sec at 7.18 percent
 * appears as 7.180. That differs from coupon_rate in the term sheet file,
 * which is a decimal fraction, and the column names are what say so. Any
 * extra columns such as source or fred_series are ignored, so vendor files
 * load unedited.
 */
public final class CurveCsvLoader {

    public static final int MAX_OBSERVATION_SPREAD_DAYS = 7;

    private CurveCsvLoader() {
    }

    public record MarketCurve(String currency, LocalDate asOf, LocalDate earliestObservation, ZeroCurve curve) {
    }

    private record Pillar(LocalDate date, double tenorYears, double zeroRate) {
    }

    public static Map<String, MarketCurve> load(Path path) {
        CsvTable table = CsvTable.read(path);
        Map<String, List<Pillar>> grouped = new LinkedHashMap<>();

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String currency = row.string("currency").toUpperCase(java.util.Locale.ROOT);
            double tenor = row.number("tenor_years");
            double yieldPct = row.number("yield_pct");
            if (!(tenor > 0.0)) {
                throw new IllegalArgumentException(
                        row.location() + ": tenor_years must be positive, got " + tenor);
            }
            grouped.computeIfAbsent(currency, key -> new ArrayList<>())
                    .add(new Pillar(row.date("date"), tenor, yieldPct / 100.0));
        }

        if (grouped.isEmpty()) {
            throw new IllegalArgumentException(path + ": no curve pillars found");
        }

        Map<String, MarketCurve> out = new LinkedHashMap<>(grouped.size());
        for (Map.Entry<String, List<Pillar>> entry : grouped.entrySet()) {
            List<Pillar> pillars = new ArrayList<>(entry.getValue());
            pillars.sort(Comparator.comparingDouble(Pillar::tenorYears));

            LocalDate earliest = pillars.get(0).date();
            LocalDate latest = earliest;
            for (Pillar pillar : pillars) {
                if (pillar.date().isBefore(earliest)) {
                    earliest = pillar.date();
                }
                if (pillar.date().isAfter(latest)) {
                    latest = pillar.date();
                }
            }
            long spread = ChronoUnit.DAYS.between(earliest, latest);
            if (spread > MAX_OBSERVATION_SPREAD_DAYS) {
                throw new IllegalArgumentException(
                        path + ": " + entry.getKey() + " curve mixes observations " + spread
                                + " days apart (" + earliest + " to " + latest + "), which is not one snapshot");
            }

            double[] tenors = new double[pillars.size()];
            double[] rates = new double[pillars.size()];
            for (int i = 0; i < pillars.size(); i++) {
                tenors[i] = pillars.get(i).tenorYears();
                rates[i] = pillars.get(i).zeroRate();
            }
            try {
                out.put(entry.getKey(), new MarketCurve(
                        entry.getKey(), latest, earliest, new ZeroCurve(tenors, rates)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        path + ": " + entry.getKey() + " curve: " + e.getMessage(), e);
            }
        }
        return Map.copyOf(out);
    }
}
