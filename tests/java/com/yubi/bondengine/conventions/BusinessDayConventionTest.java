package com.yubi.bondengine.conventions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Business-day adjustment, including the month-end fallback that
 * distinguishes modified following from plain following.
 */
class BusinessDayConventionTest {

    private static final HolidayCalendar WEEKENDS = HolidayCalendar.weekendsOnly();

    @Test
    @DisplayName("NONE never adjusts, even on a weekend")
    void noneLeavesDatesAlone() {
        LocalDate saturday = LocalDate.of(2026, 6, 13);
        assertEquals(saturday, BusinessDayConvention.NONE.adjust(saturday, WEEKENDS));
    }

    @Test
    @DisplayName("FOLLOWING moves a Saturday to the next Monday")
    void followingMovesForward() {
        LocalDate saturday = LocalDate.of(2026, 6, 13);
        assertEquals(LocalDate.of(2026, 6, 15), BusinessDayConvention.FOLLOWING.adjust(saturday, WEEKENDS));
    }

    @Test
    @DisplayName("PRECEDING moves a Sunday back to the previous Friday")
    void precedingMovesBack() {
        LocalDate sunday = LocalDate.of(2026, 6, 14);
        assertEquals(LocalDate.of(2026, 6, 12), BusinessDayConvention.PRECEDING.adjust(sunday, WEEKENDS));
    }

    @Test
    @DisplayName("MODIFIED_FOLLOWING falls back when moving forward would cross the month end")
    void modifiedFollowingStaysInMonth() {

        LocalDate sunday = LocalDate.of(2026, 5, 31);
        assertEquals(LocalDate.of(2026, 6, 1), BusinessDayConvention.FOLLOWING.adjust(sunday, WEEKENDS));
        assertEquals(LocalDate.of(2026, 5, 29), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(sunday, WEEKENDS));
    }

    @Test
    @DisplayName("an injected holiday is skipped like a weekend")
    void injectedHolidayIsSkipped() {
        LocalDate monday = LocalDate.of(2026, 6, 15);
        HolidayCalendar withHoliday = HolidayCalendar.of(Set.of(monday));
        assertEquals(LocalDate.of(2026, 6, 16), BusinessDayConvention.FOLLOWING.adjust(monday, withHoliday));
    }
}
