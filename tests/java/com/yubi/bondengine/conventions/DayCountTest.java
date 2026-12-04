package com.yubi.bondengine.conventions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Day-count conventions against hand-computed values.
 *
 * <p>Every expected number here was derived by hand from the written
 * definition of the convention, not by running another implementation. That
 * matters: cross-checking two implementations only proves they agree, and
 * the failure mode this suite exists to catch is both of them being wrong in
 * the same way.
 */
class DayCountTest {

    private static final double EPS = 1e-15;

    @Test
    @DisplayName("ACT/360 counts actual days over 360")
    void act360() {

        assertEquals(31.0 / 360.0, DayCount.of("ACT/360")
                .yearFraction(LocalDate.of(2025, 1, 15), LocalDate.of(2025, 2, 15)), EPS);
    }

    @Test
    @DisplayName("ACT/365F counts actual days over a fixed 365")
    void act365f() {
        assertEquals(31.0 / 365.0, DayCount.of("ACT/365F")
                .yearFraction(LocalDate.of(2025, 1, 15), LocalDate.of(2025, 2, 15)), EPS);
    }

    @Test
    @DisplayName("ACT/365F denominator ignores leap years")
    void act365fIgnoresLeapYear() {

        assertEquals(366.0 / 365.0, DayCount.of("ACT/365F")
                .yearFraction(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)), EPS);
    }

    @Test
    @DisplayName("30/360 Bond Basis treats every month as 30 days")
    void thirty360BondBasisRegular() {
        assertEquals(30.0 / 360.0, DayCount.of("30/360")
                .yearFraction(LocalDate.of(2025, 1, 15), LocalDate.of(2025, 2, 15)), EPS);
    }

    @Test
    @DisplayName("30/360 Bond Basis: D1=31 becomes 30")
    void thirty360BondBasisD1Is31() {

        assertEquals(90.0 / 360.0, DayCount.of("30/360")
                .yearFraction(LocalDate.of(2025, 1, 31), LocalDate.of(2025, 4, 30)), EPS);
    }

    @Test
    @DisplayName("30/360 Bond Basis and 30E/360 diverge when D2=31 and D1<30")
    void bondBasisVersusEurobond() {
        LocalDate start = LocalDate.of(2025, 2, 28);
        LocalDate end = LocalDate.of(2025, 3, 31);

        assertEquals(33.0 / 360.0, DayCount.of("30/360").yearFraction(start, end), EPS);

        assertEquals(32.0 / 360.0, DayCount.of("30E/360").yearFraction(start, end), EPS);
    }

    @Test
    @DisplayName("30/360 US: last day of February on both ends gives exactly one year")
    void thirty360UsBothEndOfFebruary() {

        LocalDate start = LocalDate.of(2024, 2, 29);
        LocalDate end = LocalDate.of(2025, 2, 28);
        assertEquals(1.0, DayCount.of("30/360US").yearFraction(start, end), EPS);
        assertEquals(359.0 / 360.0, DayCount.of("30/360").yearFraction(start, end), EPS);
    }

    @Test
    @DisplayName("30/360 US: start on last day of February rolls D1 to 30")
    void thirty360UsStartEndOfFebruary() {
        LocalDate start = LocalDate.of(2025, 2, 28);
        LocalDate end = LocalDate.of(2025, 8, 31);

        assertEquals(181.0 / 360.0, DayCount.of("30/360US").yearFraction(start, end), EPS);

        assertEquals(183.0 / 360.0, DayCount.of("30/360").yearFraction(start, end), EPS);
        assertNotEquals(
                DayCount.of("30/360US").yearFraction(start, end),
                DayCount.of("30/360").yearFraction(start, end));
    }

    @Test
    @DisplayName("ACT/ACT ISMA returns exactly 1/frequency for a full period")
    void actActIsmaFullPeriod() {

        LocalDate start = LocalDate.of(2025, 1, 15);
        LocalDate end = LocalDate.of(2025, 7, 15);
        AccrualContext ctx = new AccrualContext(start, end, 2);
        assertEquals(0.5, DayCount.of("ACT/ACT").yearFraction(start, end, ctx), EPS);
    }

    @Test
    @DisplayName("ACT/ACT ISMA prorates a partial period by actual days")
    void actActIsmaPartialPeriod() {
        LocalDate start = LocalDate.of(2025, 1, 15);
        LocalDate end = LocalDate.of(2025, 7, 15);
        AccrualContext ctx = new AccrualContext(start, end, 2);

        assertEquals(90.0 / (181.0 * 2.0), DayCount.of("ACT/ACT")
                .yearFraction(start, LocalDate.of(2025, 4, 15), ctx), EPS);
    }

    @Test
    @DisplayName("a zero-length interval is a zero year fraction under every convention")
    void zeroLengthInterval() {
        LocalDate d = LocalDate.of(2025, 6, 30);
        for (String code : new String[]{"ACT/360", "ACT/365F", "30/360", "30/360US", "30E/360"}) {
            assertEquals(0.0, DayCount.of(code).yearFraction(d, d), EPS, code);
        }
    }

    @Test
    @DisplayName("unknown convention codes are rejected, not guessed")
    void unknownConventionRejected() {
        assertThrows(IllegalArgumentException.class, () -> DayCount.of("ACT/366"));
        assertThrows(IllegalArgumentException.class, () -> DayCount.of(null));
    }

    @Test
    @DisplayName("convention codes are accepted in common spellings")
    void codeAliases() {
        assertEquals("ACT/360", DayCount.of("actual/360").code());
        assertEquals("ACT/365F", DayCount.of("ACT-365").code());
        assertEquals("30E/360", DayCount.of("eurobond").code());
        assertEquals("ACT/ACT", DayCount.of("act/act isma").code());
    }
}
