package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.CouponSchedule;
import com.yubi.bondengine.domain.TermSheet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads step-up coupon schedules from CSV and attaches them to term sheets.
 *
 * <p>Required columns are bond_id, start_date, end_date and rate. Rows are
 * grouped by bond_id and sorted by start_date, so the file need not be
 * ordered; what it must be is complete, because CouponSchedule.StepUp
 * rejects gaps between steps and TermSheet rejects a schedule that does not
 * span issue to maturity. A partial step-up schedule is a mispricing waiting
 * to happen, so it is refused at load time rather than priced.
 *
 * <p>rate is a decimal fraction, matching coupon_rate in the term sheet
 * file: 8.65 percent is 0.0865.
 */
public final class CouponScheduleCsvLoader {

    private CouponScheduleCsvLoader() {
    }

    public static Map<String, CouponSchedule> load(Path path) {
        CsvTable table = CsvTable.read(path);
        Map<String, List<CouponSchedule.Step>> grouped = new LinkedHashMap<>();

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String bondId = row.string("bond_id");
            try {
                grouped.computeIfAbsent(bondId, key -> new ArrayList<>()).add(new CouponSchedule.Step(
                        row.date("start_date"), row.date("end_date"), row.number("rate")));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(row.location() + ": " + e.getMessage(), e);
            }
        }

        if (grouped.isEmpty()) {
            throw new IllegalArgumentException(path + ": no coupon schedule rows found");
        }

        Map<String, CouponSchedule> out = new LinkedHashMap<>(grouped.size());
        for (Map.Entry<String, List<CouponSchedule.Step>> entry : grouped.entrySet()) {
            List<CouponSchedule.Step> steps = new ArrayList<>(entry.getValue());
            steps.sort(Comparator.comparing(CouponSchedule.Step::startDate));
            try {
                out.put(entry.getKey(), CouponSchedule.stepUp(steps));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        path + ": instrument '" + entry.getKey() + "': " + e.getMessage(), e);
            }
        }
        return Map.copyOf(out);
    }

    public static List<TermSheet> attach(List<TermSheet> sheets, Path path) {
        Map<String, CouponSchedule> schedules = load(path);
        return ScheduleAttachment.apply(sheets, schedules, path, "coupon schedule",
                TermSheet::withCouponSchedule);
    }
}
