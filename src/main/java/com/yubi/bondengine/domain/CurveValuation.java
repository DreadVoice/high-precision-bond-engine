package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * One instrument valued off a zero curve, set against its quoted price.
 *
 * <p>Two numbers price a bond and they answer different questions. A single
 * quoted yield discounts every flow at the same rate, which is the market's
 * quoting convention rather than a belief about the term structure. A curve
 * discounts each flow at the rate for its own tenor, which is what the flows
 * are actually worth if the curve is right.
 *
 * <p>The difference between them is the interesting output, and it is
 * reported two ways because the two framings suit different readers.
 * {@code basisPer100} is the price difference, which is what a trader sees.
 * {@code spreadBasisPoints} is the same disagreement expressed as the parallel
 * yield shift that would close it, obtained by inverting the curve price back
 * through the single-yield formula: positive means the instrument is quoted
 * cheap to the curve.
 *
 * <p>The curve's own as-of date travels with the valuation, because a price
 * from a curve is only as current as the curve, and a reader who cannot see
 * that date cannot judge the number.
 */
public record CurveValuation(
        String bondId,
        String currency,
        LocalDate curveAsOf,
        double curveCleanPrice,
        double curveDirtyPrice,
        double curveImpliedYield,
        double quotedCleanPrice,
        double quotedDirtyPrice,
        double quotedYield,
        double basisPer100,
        double spreadBasisPoints
) {

    public CurveValuation {
        if (bondId == null || bondId.isBlank()) {
            throw new IllegalArgumentException("curve valuation requires a bondId");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException(bondId + ": curve valuation requires a currency");
        }
        Objects.requireNonNull(curveAsOf, "curveAsOf");
    }

    public static CurveValuation of(String currency, LocalDate curveAsOf, PricingResult quoted,
                                    double curveDirtyPrice, double curveImpliedYield) {
        double curveClean = curveDirtyPrice - quoted.accruedInterest();
        return new CurveValuation(
                quoted.bondId(), currency, curveAsOf,
                curveClean, curveDirtyPrice, curveImpliedYield,
                quoted.cleanPrice(), quoted.dirtyPrice(), quoted.yieldToMaturity(),
                curveDirtyPrice - quoted.dirtyPrice(),
                (quoted.yieldToMaturity() - curveImpliedYield) * 10_000.0);
    }

    public boolean quotedCheapToCurve() {
        return spreadBasisPoints > 0.0;
    }
}
