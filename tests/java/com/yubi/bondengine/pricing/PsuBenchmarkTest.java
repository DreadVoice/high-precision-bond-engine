package com.yubi.bondengine.pricing;

import com.yubi.bondengine.curves.DiscountCurve;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.io.CurveCsvLoader;
import com.yubi.bondengine.io.MarketQuote;
import com.yubi.bondengine.io.MarketDataCsvLoader;
import com.yubi.bondengine.io.TermSheetCsvLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two real Indian PSU bonds, priced against externally computed values.
 *
 * <p>The expected numbers below were produced by a separate from-scratch
 * implementation that shares no code with the engine: its own backward
 * schedule generation, its own weekend adjustment, its own day counts and
 * its own discounting. Asserting the engine against itself only proves
 * self-consistency, which is exactly the property a systematic error
 * preserves, so the comparison has to come from outside.
 *
 * <p>Both instruments are annual-pay ACT/365 with roughly 3.9 years to run,
 * priced at the supplied 5-year CCIL benchmark of 7.18 percent. They differ
 * only in coupon and business-day convention, which makes them a clean pair:
 * the 7.52 percent issue must price above par and the 7.00 percent issue
 * below it, at the same yield, on the same curve.
 */
class PsuBenchmarkTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 12, 4);
    private static final Path TERM_SHEETS = Path.of("tests", "resources", "benchmark", "psu-termsheets.csv");
    private static final Path MARKET_DATA = Path.of("tests", "resources", "benchmark", "psu-marketdata.csv");
    private static final Path GSEC_CURVE = Path.of("tests", "resources", "benchmark", "gsec-curve.csv");

    private static PricingResult price(String id) {
        List<TermSheet> sheets = TermSheetCsvLoader.load(TERM_SHEETS);
        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(MARKET_DATA);
        TermSheet ts = sheets.stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
        return BondPricer.priceFromYield(ts, SETTLEMENT, quotes.get(id).value());
    }

    private static TermSheet sheet(String id) {
        return TermSheetCsvLoader.load(TERM_SHEETS).stream()
                .filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("Power Finance Corporation 7.52% 2030 matches the independent valuation")
    void powerFinanceCorporation() {
        PricingResult r = price("INE134E07570");

        assertEquals(101.084595, r.cleanPrice(), 5e-7);
        assertEquals(0.988932, r.accruedInterest(), 5e-7);
        assertEquals(102.073526, r.dirtyPrice(), 5e-7);
        assertEquals(3.4706, r.macaulayDuration(), 5e-5);
        assertEquals(3.2381, r.modifiedDuration(), 5e-5);
        assertEquals(0.033052, r.dv01(), 5e-7);
        assertEquals(14.1898, r.convexity(), 5e-5);
        assertEquals(3.8685, r.weightedAverageLife(), 5e-5);
        r.assertPriceIdentity(BondPricer.ROUND_TRIP_TOLERANCE);
    }

    @Test
    @DisplayName("REC Limited 7.00% 2030 matches the independent valuation")
    void recLimited() {
        PricingResult r = price("INE020B07HN5");

        assertEquals(99.385689, r.cleanPrice(), 5e-7);
        assertEquals(0.556164, r.accruedInterest(), 5e-7);
        assertEquals(99.941854, r.dirtyPrice(), 5e-7);
        assertEquals(3.5436, r.macaulayDuration(), 5e-5);
        assertEquals(3.3062, r.modifiedDuration(), 5e-5);
        assertEquals(0.033043, r.dv01(), 5e-7);
        assertEquals(14.6702, r.convexity(), 5e-5);
        assertEquals(3.9205, r.weightedAverageLife(), 5e-5);
        r.assertPriceIdentity(BondPricer.ROUND_TRIP_TOLERANCE);
    }

    @Test
    @DisplayName("accrued interest is the exact day count, not an approximation")
    void accruedIsExactDayCount() {
        assertEquals(7.52 * 48.0 / 365.0, price("INE134E07570").accruedInterest(), 1e-12,
                "48 days from 2026-10-17 at 7.52% on ACT/365");
        assertEquals(7.00 * 29.0 / 365.0, price("INE020B07HN5").accruedInterest(), 1e-12,
                "29 days from 2026-11-05 at 7.00% on ACT/365");
    }

    @Test
    @DisplayName("at one yield, the higher coupon prices above par and the lower below it")
    void couponAboveAndBelowYield() {
        PricingResult pfc = price("INE134E07570");
        PricingResult rec = price("INE020B07HN5");

        assertTrue(pfc.cleanPrice() > 100.0, "7.52% coupon at 7.18% yield must be above par");
        assertTrue(rec.cleanPrice() < 100.0, "7.00% coupon at 7.18% yield must be below par");
        assertEquals(pfc.yieldToMaturity(), rec.yieldToMaturity(), 0.0);
    }

    @Test
    @DisplayName("pricing off the CCIL G-Sec curve matches the independent curve valuation")
    void curveDiscountingMatchesIndependentValue() {
        DiscountCurve inr = CurveCsvLoader.load(GSEC_CURVE).get("INR").curve();

        assertEquals(101.540286,
                BondPricer.dirtyPriceFromCurve(sheet("INE134E07570"), SETTLEMENT, inr), 5e-7);
        assertEquals(99.390029,
                BondPricer.dirtyPriceFromCurve(sheet("INE020B07HN5"), SETTLEMENT, inr), 5e-7);
    }

    @Test
    @DisplayName("the curve price differs from the single-yield price, and in the direction the curve implies")
    void curvePriceReflectsTheTermStructure() {
        DiscountCurve inr = CurveCsvLoader.load(GSEC_CURVE).get("INR").curve();
        PricingResult flat = price("INE134E07570");
        double curveDirty = BondPricer.dirtyPriceFromCurve(sheet("INE134E07570"), SETTLEMENT, inr);

        assertTrue(curveDirty < flat.dirtyPrice(),
                "the curve discounts harder than the flat quote: its zero rates are continuously "
                        + "compounded, so the roughly 7.10 percent it implies at this tenor is a higher "
                        + "annual-equivalent rate than the quoted 7.18 percent");
        assertTrue(Math.abs(curveDirty - flat.dirtyPrice()) > 0.1,
                "the difference must be material enough to matter, not rounding");
    }
}
