package com.yubi.bondengine.conventions;

import java.time.LocalDate;

/**
 * How a scheduled date that is not a business day is adjusted.
 *
 * <p>Adjustment moves payment dates only, never the accrual window used for
 * interest.
 */
public enum BusinessDayConvention {

    NONE,

    FOLLOWING,

    MODIFIED_FOLLOWING,

    PRECEDING;

    public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
        if (this == NONE || calendar.isBusinessDay(date)) {
            return date;
        }
        return switch (this) {
            case NONE -> date;
            case FOLLOWING -> next(date, calendar);
            case PRECEDING -> previous(date, calendar);
            case MODIFIED_FOLLOWING -> {
                LocalDate fwd = next(date, calendar);
                yield fwd.getMonthValue() == date.getMonthValue() ? fwd : previous(date, calendar);
            }
        };
    }

    private static LocalDate next(LocalDate date, HolidayCalendar cal) {
        LocalDate d = date;
        while (!cal.isBusinessDay(d)) d = d.plusDays(1);
        return d;
    }

    private static LocalDate previous(LocalDate date, HolidayCalendar cal) {
        LocalDate d = date;
        while (!cal.isBusinessDay(d)) d = d.minusDays(1);
        return d;
    }

    public static BusinessDayConvention of(String code) {
        String c = code == null ? "" : code.trim().toUpperCase().replace("-", "_").replace(" ", "_");
        return switch (c) {
            case "", "NONE", "UNADJUSTED" -> NONE;
            case "F", "FOLLOWING" -> FOLLOWING;
            case "MF", "MODIFIED_FOLLOWING", "MODFOLLOWING" -> MODIFIED_FOLLOWING;
            case "P", "PRECEDING", "PREVIOUS" -> PRECEDING;
            default -> throw new IllegalArgumentException("Unknown business day convention: " + code);
        };
    }
}
