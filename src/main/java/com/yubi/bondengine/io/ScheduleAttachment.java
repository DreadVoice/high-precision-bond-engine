package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.TermSheet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Joins an auxiliary schedule file onto a loaded set of term sheets.
 *
 * <p>Shared by the coupon-schedule and amortization loaders because the join
 * is the part that is easy to get quietly wrong. A bond_id present in the
 * schedule file but absent from the term sheets means the two files disagree
 * about the portfolio, and the usual outcome of ignoring that is a step-up or
 * amortizing instrument priced as a plain bullet bond with no warning
 * anywhere. Every schedule row must find its instrument, or the load fails
 * naming the id.
 */
final class ScheduleAttachment {

    private ScheduleAttachment() {
    }

    static <S> List<TermSheet> apply(List<TermSheet> sheets,
                                     Map<String, S> schedules,
                                     Path path,
                                     String description,
                                     BiFunction<TermSheet, S, TermSheet> combiner) {
        Set<String> matched = new HashSet<>(schedules.size());
        List<TermSheet> out = new ArrayList<>(sheets.size());

        for (TermSheet sheet : sheets) {
            S schedule = schedules.get(sheet.id());
            if (schedule == null) {
                out.add(sheet);
                continue;
            }
            matched.add(sheet.id());
            try {
                out.add(combiner.apply(sheet, schedule));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        path + ": " + description + " for '" + sheet.id() + "': " + e.getMessage(), e);
            }
        }

        for (String id : schedules.keySet()) {
            if (!matched.contains(id)) {
                throw new IllegalArgumentException(
                        path + ": " + description + " references unknown instrument '" + id + "'");
            }
        }
        return List.copyOf(out);
    }
}
