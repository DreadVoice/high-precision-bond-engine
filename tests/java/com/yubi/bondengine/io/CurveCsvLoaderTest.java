package com.yubi.bondengine.io;

import com.yubi.bondengine.curves.ZeroCurve;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loading published curve files.
 *
 * <p>The two files this is written against are real vendor shapes: a CCIL
 * G-Sec file with a source column and a FRED constant-maturity file with a
 * fred_series column and one tenor observed five days after the other. Both
 * must load unedited, because requiring a human to reshape a vendor file
 * before pricing is how stale curves get into production. What must not load
 * is a file whose rows are weeks apart, since averaging those into one term
 * structure produces a curve that never existed.
 */
class CurveCsvLoaderTest {

    @TempDir
    Path tmp;

    private Path write(String name, String... lines) throws IOException {
        Path p = tmp.resolve(name);
        Files.writeString(p, String.join(System.lineSeparator(), lines) + System.lineSeparator());
        return p;
    }

    @Test
    @DisplayName("the CCIL G-Sec file loads unedited and converts percent to decimal")
    void loadsGsecCurve() {
        Map<String, CurveCsvLoader.MarketCurve> curves =
                CurveCsvLoader.load(Path.of("tests", "resources", "benchmark", "gsec-curve.csv"));

        assertEquals(1, curves.size());
        CurveCsvLoader.MarketCurve inr = curves.get("INR");
        assertEquals(LocalDate.of(2026, 11, 27), inr.asOf());
        assertEquals(5, inr.curve().pillarCount());

        assertEquals(Math.exp(-0.0718 * 5.0), inr.curve().discountFactor(5.0), 1e-15,
                "yield_pct 7.180 must be read as the decimal rate 0.0718");
        assertEquals(Math.exp(-0.0728 * 10.0), inr.curve().discountFactor(10.0), 1e-15);
    }

    @Test
    @DisplayName("the FRED constant-maturity file loads despite its extra column and split dates")
    void loadsTreasuryCurve() {
        Map<String, CurveCsvLoader.MarketCurve> curves =
                CurveCsvLoader.load(Path.of("tests", "resources", "benchmark", "ust-curve.csv"));

        CurveCsvLoader.MarketCurve usd = curves.get("USD");
        assertEquals(LocalDate.of(2026, 11, 30), usd.asOf(), "asOf is the latest observation");
        assertEquals(LocalDate.of(2026, 11, 25), usd.earliestObservation());
        assertEquals(2, usd.curve().pillarCount());
        assertEquals(Math.exp(-0.0465 * 5.0), usd.curve().discountFactor(5.0), 1e-15);
    }

    @Test
    @DisplayName("INVARIANT: a curve interpolated between pillars never implies a negative forward")
    void interpolationKeepsForwardsPositive() {
        ZeroCurve curve = CurveCsvLoader.load(
                Path.of("tests", "resources", "benchmark", "gsec-curve.csv")).get("INR").curve();

        double previous = 1.0;
        for (int i = 1; i <= 2000; i++) {
            double years = i * 0.01;
            double df = curve.discountFactor(years);
            assertTrue(df < previous,
                    "discount factor must be strictly decreasing, broke at " + years);
            previous = df;
        }
    }

    @Test
    @DisplayName("a curve stitched from observations weeks apart is refused")
    void staleMixedObservationsAreRefused() throws IOException {
        Path p = write("stale.csv",
                "date,currency,tenor_years,yield_pct",
                "2026-10-01,INR,2,6.780",
                "2026-11-27,INR,5,7.180");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CurveCsvLoader.load(p));
        assertTrue(e.getMessage().contains("not one snapshot"), e.getMessage());
    }

    @Test
    @DisplayName("duplicate tenors and non-positive tenors are refused")
    void malformedPillarsAreRefused() throws IOException {
        Path duplicate = write("dup.csv",
                "date,currency,tenor_years,yield_pct",
                "2026-11-27,INR,5,7.180",
                "2026-11-27,INR,5,7.200");
        assertThrows(IllegalArgumentException.class, () -> CurveCsvLoader.load(duplicate));

        Path zero = write("zero.csv",
                "date,currency,tenor_years,yield_pct",
                "2026-11-27,INR,0,7.180");
        assertThrows(IllegalArgumentException.class, () -> CurveCsvLoader.load(zero));
    }

    @Test
    @DisplayName("currencies are kept apart rather than merged into one curve")
    void currenciesAreSeparate() throws IOException {
        Path p = write("mixed.csv",
                "date,currency,tenor_years,yield_pct",
                "2026-11-27,INR,5,7.180",
                "2026-11-27,USD,5,4.650");

        Map<String, CurveCsvLoader.MarketCurve> curves = CurveCsvLoader.load(p);
        assertEquals(2, curves.size());
        assertEquals(1, curves.get("INR").curve().pillarCount());
        assertEquals(1, curves.get("USD").curve().pillarCount());
    }
}
