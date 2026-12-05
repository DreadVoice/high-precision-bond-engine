package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.TermSheet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads term sheets from CSV.
 *
 * <p>Required columns are id, issue_date, maturity_date, coupon_rate,
 * frequency, day_count and face_value. Optional ones are first_coupon_date,
 * penultimate_coupon_date, business_day_convention, end_of_month and
 * stub_discounting.
 *
 * <p>stub_discounting is COMPOUNDED when absent, which is what the textbook
 * price formula does and what most markets quote. SIMPLE selects the US
 * Treasury auction convention of 31 CFR Part 356 Appendix B, where the
 * fractional first period earns simple interest. The column exists because
 * that choice is not derivable from the dates: two instruments with
 * identical schedules can be quoted under either convention, and they differ
 * only when settlement falls between coupon dates.
 *
 * <p>coupon_rate is a decimal fraction: 8 percent is 0.08. This is stated in
 * the README because percent-versus-decimal is the single most common
 * ingestion error in rates systems, and a loader that guesses is worse than
 * one that insists.
 */
public final class TermSheetCsvLoader {

    private TermSheetCsvLoader() {
    }

    public static List<TermSheet> load(Path path) {
        CsvTable table = CsvTable.read(path);
        List<TermSheet> out = new ArrayList<>(table.rowCount());
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String id = row.string("id");
            if (!seen.add(id)) {
                throw new IllegalArgumentException(row.location() + ": duplicate instrument id '" + id + "'");
            }
            try {
                out.add(new TermSheet(
                        id,
                        row.date("issue_date"),
                        row.date("maturity_date"),
                        row.number("coupon_rate"),
                        Frequency.of(row.string("frequency")),
                        DayCount.of(row.string("day_count")),
                        row.number("face_value"),
                        row.dateOrNull("first_coupon_date"),
                        row.dateOrNull("penultimate_coupon_date"),
                        BusinessDayConvention.of(row.stringOr("business_day_convention", "NONE")),
                        row.booleanOr("end_of_month", false))
                        .withStubDiscounting(
                                StubDiscounting.of(row.stringOr("stub_discounting", ""))));
            } catch (IllegalArgumentException e) {

                throw new IllegalArgumentException(row.location() + ": " + e.getMessage(), e);
            }
        }

        if (out.isEmpty()) {
            throw new IllegalArgumentException(path + ": no term sheets found");
        }
        return List.copyOf(out);
    }
}
