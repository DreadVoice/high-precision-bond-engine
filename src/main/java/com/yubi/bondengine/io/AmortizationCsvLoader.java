package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.AmortizationSchedule;
import com.yubi.bondengine.domain.TermSheet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads principal amortization schedules from CSV and attaches them to term
 * sheets.
 *
 * <p>Required columns are bond_id, date and principal_fraction. Rows are
 * grouped by bond_id and sorted by date. principal_fraction is a decimal
 * fraction of original face value, so a bond repaying half its principal in
 * each of two tranches has two rows of 0.5. The fractions must sum to
 * exactly one and the last date must be the maturity date, both enforced by
 * AmortizationSchedule: a schedule that repays 99 percent of principal
 * leaves a balance that no contract describes, and silently pricing it would
 * be worse than refusing the file.
 */
public final class AmortizationCsvLoader {

    private AmortizationCsvLoader() {
    }

    public static Map<String, AmortizationSchedule> load(Path path) {
        CsvTable table = CsvTable.read(path);
        Map<String, List<AmortizationSchedule.Tranche>> grouped = new LinkedHashMap<>();

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String bondId = row.string("bond_id");
            try {
                grouped.computeIfAbsent(bondId, key -> new ArrayList<>()).add(
                        new AmortizationSchedule.Tranche(row.date("date"), row.number("principal_fraction")));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(row.location() + ": " + e.getMessage(), e);
            }
        }

        if (grouped.isEmpty()) {
            throw new IllegalArgumentException(path + ": no amortization rows found");
        }

        Map<String, AmortizationSchedule> out = new LinkedHashMap<>(grouped.size());
        for (Map.Entry<String, List<AmortizationSchedule.Tranche>> entry : grouped.entrySet()) {
            List<AmortizationSchedule.Tranche> tranches = new ArrayList<>(entry.getValue());
            tranches.sort(Comparator.comparing(AmortizationSchedule.Tranche::date));
            try {
                out.put(entry.getKey(), AmortizationSchedule.tranches(tranches));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        path + ": instrument '" + entry.getKey() + "': " + e.getMessage(), e);
            }
        }
        return Map.copyOf(out);
    }

    public static List<TermSheet> attach(List<TermSheet> sheets, Path path) {
        Map<String, AmortizationSchedule> schedules = load(path);
        return ScheduleAttachment.apply(sheets, schedules, path, "amortization schedule",
                TermSheet::withAmortization);
    }
}
