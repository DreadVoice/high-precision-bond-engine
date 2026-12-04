package com.yubi.bondengine.conventions;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

public interface HolidayCalendar {

    boolean isHoliday(LocalDate date);

    default boolean isWeekend(LocalDate date) {
        DayOfWeek d = date.getDayOfWeek();
        return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
    }

    default boolean isBusinessDay(LocalDate date) {
        return !isWeekend(date) && !isHoliday(date);
    }

    static HolidayCalendar weekendsOnly() {
        return date -> false;
    }

    static HolidayCalendar of(Set<LocalDate> holidays) {
        Set<LocalDate> copy = Set.copyOf(holidays);
        return copy::contains;
    }
}
