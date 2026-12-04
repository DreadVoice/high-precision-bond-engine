package com.yubi.bondengine.elasticity;

import java.util.Objects;

/**
 * What the demand curve says about one instrument at its valued price.
 *
 * <p>Elasticity is recomputed numerically from the calibrated curve rather
 * than copied from the input. That is deliberate: if the calibration is
 * wrong, the elasticity reported back will not match the elasticity
 * supplied, and the test suite asserts they agree. Echoing the input would
 * make that whole class of error invisible.
 *
 * <p>The analysis holds its originating spec rather than copying fields out
 * of it, so the curve it describes can always be rebuilt exactly, and the
 * model that produced a figure travels with the figure.
 *
 * <p>interiorRevenueOptimum is the honest part. Under constant elasticity,
 * revenue is proportional to price raised to one minus the elasticity, which
 * is monotone in price, so no revenue-maximising price exists and a search
 * returns whichever end of the bracket it was given. Reporting that boundary
 * as an optimum would be a fabricated number, so the flag says when the
 * figure is a genuine interior maximum and when it is merely the edge of the
 * searched range.
 */
public record DemandAnalysis(
        DemandSpec spec,
        double offerPrice,
        double elasticity,
        double revenueAtOffer,
        boolean elastic,
        double revenueMaximisingPrice,
        boolean interiorRevenueOptimum
) {
    private static final double SEARCH_LOW_FACTOR = 0.5;
    private static final double SEARCH_HIGH_FACTOR = 1.5;

    public DemandAnalysis {
        Objects.requireNonNull(spec, "spec");
    }

    public static DemandAnalysis of(DemandSpec spec, double offerPrice) {
        Objects.requireNonNull(spec, "spec");
        DemandCurve curve = spec.curveAt(offerPrice);

        double lo = offerPrice * SEARCH_LOW_FACTOR;
        double hi = offerPrice * SEARCH_HIGH_FACTOR;
        double best = ElasticityCalculator.revenueMaximisingPrice(curve, lo, hi);

        double margin = (hi - lo) * 1e-6;
        boolean interior = spec.hasInteriorRevenueOptimum()
                && best > lo + margin && best < hi - margin;

        return new DemandAnalysis(
                spec,
                offerPrice,
                ElasticityCalculator.elasticity(curve, offerPrice),
                ElasticityCalculator.revenue(curve, offerPrice),
                ElasticityCalculator.isElastic(curve, offerPrice),
                best,
                interior);
    }

    public String bondId() {
        return spec.bondId();
    }

    public DemandSpec.Model model() {
        return spec.model();
    }

    public double baselineVolume() {
        return spec.baselineVolume();
    }

    public DemandCurve curve() {
        return spec.curveAt(offerPrice);
    }

    public String revenueDirection() {
        if (interiorRevenueOptimum) {
            return "interior maximum";
        }
        return elastic ? "revenue rises as price falls" : "revenue rises as price rises";
    }
}
