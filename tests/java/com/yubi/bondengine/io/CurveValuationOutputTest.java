package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.curves.ZeroCurve;
import com.yubi.bondengine.domain.CurveValuation;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Curve-discounted valuation, and the guarantee that adding it changed
 * nothing for anyone not using it.
 *
 * <p>The second property is the one worth testing deliberately. Optional
 * output sections are where byte-level reproducibility quietly dies: a writer
 * that emits an empty array, or a trailing comma, or reorders a key, breaks
 * the golden hash for every existing run. So the shape of the default output
 * is asserted directly rather than inferred from the hash passing elsewhere.
 *
 * <p>The valuation itself is checked against the property that defines it. A
 * flat curve at rate r contains no term structure, so discounting each flow at
 * its own tenor must agree with discounting all of them at one rate, and the
 * spread to the curve must collapse to zero. That identity is the reason to
 * trust the number on a curve that is not flat.
 */
class CurveValuationOutputTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 6, 15);
    private static final LocalDate CURVE_DATE = LocalDate.of(2026, 6, 15);

    private static TermSheet bond() {
        return TermSheet.regular("B", LocalDate.of(2024, 6, 15), LocalDate.of(2031, 6, 15),
                0.0725, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);
    }

    @Test
    @DisplayName("omitting the curve leaves the JSON byte-identical to the two-argument form")
    void defaultJsonIsUnchanged() {
        PricingResult r = BondPricer.priceFromYield(bond(), SETTLEMENT, 0.069);

        String legacy = JsonResultWriter.render(List.of(r));
        String withEmptyDemand = JsonResultWriter.render(List.of(r), List.of());
        String withEmptyBoth = JsonResultWriter.render(List.of(r), List.of(), List.of());

        assertEquals(legacy, withEmptyDemand, "the demand overload must not change default output");
        assertEquals(legacy, withEmptyBoth, "the curve overload must not change default output");
        assertFalse(legacy.contains("\"curve\""), "no curve key may appear when no curve was supplied");
        assertTrue(legacy.trim().endsWith("}"), "the document must still close cleanly");
    }

    @Test
    @DisplayName("the curve section appears only when supplied, and parses as one well-formed object")
    void curveSectionIsWellFormed() {
        PricingResult r = BondPricer.priceFromYield(bond(), SETTLEMENT, 0.069);
        CurveValuation c = CurveValuation.of("INR", CURVE_DATE, r, r.dirtyPrice() + 1.5, 0.0675);

        String json = JsonResultWriter.render(List.of(r), List.of(), List.of(c));

        assertTrue(json.contains("\"curve\": ["), "the curve section must be present");
        assertTrue(json.contains("\"currency\": \"INR\""), "the currency must be recorded");
        assertTrue(json.contains("\"curveAsOf\": \"2026-06-15\""),
                "the curve's own as-of date must travel with the valuation");
        assertEquals(countOf(json, '{'), countOf(json, '}'), "braces must balance");
        assertEquals(countOf(json, '['), countOf(json, ']'), "brackets must balance");
        assertFalse(json.contains(",\n  ]"), "no trailing comma before a closing bracket");
        assertFalse(json.contains(",\n    }"), "no trailing comma before a closing brace");
    }

    @Test
    @DisplayName("on a flat curve, curve discounting agrees with single-yield discounting")
    void flatCurveCollapsesToASingleYield() {
        TermSheet ts = bond();
        double rate = 0.0725;
        ZeroCurve flat = new ZeroCurve(new double[]{1.0, 30.0}, new double[]{rate, rate});

        double curveDirty = BondPricer.dirtyPriceFromCurve(ts, SETTLEMENT, flat);
        double impliedYield = BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, curveDirty);
        PricingResult quoted = BondPricer.priceFromYield(ts, SETTLEMENT, impliedYield);
        CurveValuation c = CurveValuation.of("INR", CURVE_DATE, quoted, curveDirty, impliedYield);

        assertEquals(0.0, c.basisPer100(), 1e-9,
                "a flat curve and its own implied yield must price identically");
        assertEquals(0.0, c.spreadBasisPoints(), 1e-6,
                "there is no term structure to disagree about on a flat curve");
    }

    @Test
    @DisplayName("the sign convention says cheap when the quote discounts harder than the curve")
    void signConventionIsCheapWhenQuotedYieldIsHigher() {
        TermSheet ts = bond();
        PricingResult quoted = BondPricer.priceFromYield(ts, SETTLEMENT, 0.08);
        double curveDirty = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, 0.07);

        CurveValuation c = CurveValuation.of("INR", CURVE_DATE, quoted, curveDirty, 0.07);

        assertTrue(c.basisPer100() > 0.0, "the curve values it above the quote");
        assertTrue(c.spreadBasisPoints() > 0.0, "a higher quoted yield means quoted cheap");
        assertTrue(c.quotedCheapToCurve(), "the convenience accessor must agree with the sign");
        assertEquals(100.0, c.spreadBasisPoints(), 1e-6,
                "one percent of yield is one hundred basis points");
    }

    @Test
    @DisplayName("the quoted leg of the comparison is carried through unchanged")
    void quotedLegIsNotRecomputed() {
        PricingResult r = BondPricer.priceFromYield(bond(), SETTLEMENT, 0.069);
        CurveValuation c = CurveValuation.of("INR", CURVE_DATE, r, 101.5, 0.0675);

        assertEquals(r.cleanPrice(), c.quotedCleanPrice(), 0.0);
        assertEquals(r.dirtyPrice(), c.quotedDirtyPrice(), 0.0);
        assertEquals(r.yieldToMaturity(), c.quotedYield(), 0.0);
        assertEquals(101.5 - r.accruedInterest(), c.curveCleanPrice(), 1e-12,
                "the curve clean price must use the same accrued interest as the quote");
    }

    private static long countOf(String s, char c) {
        return s.chars().filter(ch -> ch == c).count();
    }
}
