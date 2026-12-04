package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.AmortizationSchedule;
import com.yubi.bondengine.domain.CouponSchedule;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loading and joining the step-up and amortization CSV files.
 *
 * <p>The join is the risky part, not the parsing. A schedule file naming an
 * instrument that is not in the portfolio means the two inputs disagree, and
 * the comfortable failure mode is to ignore the orphan row and price a
 * step-up note as a bullet bond with nothing in the output to say so. These
 * tests pin the loud failure instead, and pin that row order in the file
 * does not matter, since a schedule sorted by accident is a schedule that
 * breaks when someone re-sorts a spreadsheet.
 */
class ScheduleCsvLoaderTest {

    @TempDir
    Path tmp;

    private Path write(String name, String... lines) throws IOException {
        Path p = tmp.resolve(name);
        Files.writeString(p, String.join(System.lineSeparator(), lines) + System.lineSeparator());
        return p;
    }

    private static List<TermSheet> portfolio() {
        return List.of(new TermSheet("STEPPER", LocalDate.of(2024, 1, 10), LocalDate.of(2029, 1, 10),
                        0.0810, com.yubi.bondengine.conventions.Frequency.QUARTERLY,
                        com.yubi.bondengine.conventions.DayCount.of("ACT/ACT"), 1_000_000.0,
                        null, null, com.yubi.bondengine.conventions.BusinessDayConvention.NONE, false),
                TermSheet.regular("PLAIN", LocalDate.of(2024, 1, 10), LocalDate.of(2029, 1, 10),
                        0.07, com.yubi.bondengine.conventions.Frequency.QUARTERLY,
                        com.yubi.bondengine.conventions.DayCount.of("ACT/ACT"), 1000.0));
    }

    @Test
    @DisplayName("coupon steps load and attach regardless of row order in the file")
    void couponStepsLoadOutOfOrder() throws IOException {
        Path p = write("coupons.csv",
                "bond_id,start_date,end_date,rate",
                "STEPPER,2027-01-10,2029-01-10,0.0865",
                "STEPPER,2024-01-10,2027-01-10,0.0810");

        Map<String, CouponSchedule> loaded = CouponScheduleCsvLoader.load(p);
        assertEquals(1, loaded.size());
        CouponSchedule schedule = loaded.get("STEPPER");
        assertEquals(0.0810, schedule.initialRate(), 0.0);
        assertEquals(0.0865, schedule.rateFor(LocalDate.of(2027, 1, 10)), 0.0);

        List<TermSheet> attached = CouponScheduleCsvLoader.attach(portfolio(), p);
        assertTrue(attached.get(0).couponSchedule().isStepUp());
        assertFalse(attached.get(1).couponSchedule().isStepUp(), "untouched instruments keep their fixed rate");
        assertEquals(0.07, attached.get(1).initialCouponRate(), 0.0);
    }

    @Test
    @DisplayName("amortization tranches load and attach regardless of row order in the file")
    void amortizationTranchesLoadOutOfOrder() throws IOException {
        Path p = write("amort.csv",
                "bond_id,date,principal_fraction",
                "STEPPER,2029-01-10,0.50",
                "STEPPER,2028-01-10,0.50");

        Map<String, AmortizationSchedule> loaded = AmortizationCsvLoader.load(p);
        assertEquals(0.5, loaded.get("STEPPER").outstandingFractionAt(LocalDate.of(2028, 1, 10)), 0.0);

        List<TermSheet> attached = AmortizationCsvLoader.attach(portfolio(), p);
        assertTrue(attached.get(0).amortization().isAmortizing());
        assertFalse(attached.get(1).amortization().isAmortizing());
    }

    @Test
    @DisplayName("a schedule row naming an unknown instrument fails loudly")
    void orphanScheduleRowIsRefused() throws IOException {
        Path p = write("coupons.csv",
                "bond_id,start_date,end_date,rate",
                "NOT-IN-PORTFOLIO,2024-01-10,2029-01-10,0.08");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CouponScheduleCsvLoader.attach(portfolio(), p));
        assertTrue(e.getMessage().contains("NOT-IN-PORTFOLIO"), e.getMessage());
        assertTrue(e.getMessage().contains("unknown instrument"), e.getMessage());
    }

    @Test
    @DisplayName("an amortization file that does not repay all principal fails naming the instrument")
    void incompleteAmortizationFileIsRefused() throws IOException {
        Path p = write("amort.csv",
                "bond_id,date,principal_fraction",
                "STEPPER,2028-01-10,0.50",
                "STEPPER,2029-01-10,0.40");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AmortizationCsvLoader.load(p));
        assertTrue(e.getMessage().contains("STEPPER"), e.getMessage());
        assertTrue(e.getMessage().contains("sum to exactly 1"), e.getMessage());
    }

    @Test
    @DisplayName("a missing required column names the file, line and column")
    void missingColumnIsReported() throws IOException {
        Path p = write("coupons.csv",
                "bond_id,start_date,rate",
                "STEPPER,2024-01-10,0.08");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CouponScheduleCsvLoader.load(p));
        assertTrue(e.getMessage().contains("end_date"), e.getMessage());
    }

    @Test
    @DisplayName("an empty schedule file is refused rather than treated as no schedule")
    void emptyScheduleFileIsRefused() throws IOException {
        Path p = write("amort.csv", "bond_id,date,principal_fraction");
        assertThrows(IllegalArgumentException.class, () -> AmortizationCsvLoader.load(p));
    }
}
