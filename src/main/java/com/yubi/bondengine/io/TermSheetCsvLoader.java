package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.TermSheet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
                        row.booleanOr("end_of_month", false)));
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
