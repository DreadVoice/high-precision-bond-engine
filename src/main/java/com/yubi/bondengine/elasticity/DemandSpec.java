package com.yubi.bondengine.elasticity;

import java.util.Locale;
import java.util.Objects;

/**
 * Per-instrument placement demand, as supplied in market data.
 *
 * <p>A published figure is a single point elasticity together with the
 * volume believed placeable at a reference price. That pair does not
 * identify a demand curve on its own: it pins one point and one slope, and
 * infinitely many curves pass through a point with a given slope. A constant
 * elasticity curve and a linear curve calibrated to the same observation
 * agree locally and diverge markedly away from it, so which one is meant
 * changes the answer to any question about a materially different price.
 *
 * <p>The model is therefore a required input rather than a default. This is
 * the same refusal to guess that the term sheet loader applies to
 * percent-versus-decimal, and for the same reason: a plausible assumption
 * silently applied is worse than a question asked.
 */
public record DemandSpec(String bondId, Model model, double elasticity, double baselineVolume) {

    public enum Model {
        CONSTANT_ELASTICITY,
        LINEAR;

        public static Model of(String raw) {
            Objects.requireNonNull(raw, "demand model");
            String key = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
            return switch (key) {
                case "CONSTANT_ELASTICITY", "CONSTANT", "ISOELASTIC" -> CONSTANT_ELASTICITY;
                case "LINEAR" -> LINEAR;
                default -> throw new IllegalArgumentException(
                        "unknown demand_model '" + raw + "'; expected CONSTANT_ELASTICITY or LINEAR");
            };
        }
    }

    public DemandSpec {
        if (bondId == null || bondId.isBlank()) {
            throw new IllegalArgumentException("demand spec bondId must not be blank");
        }
        Objects.requireNonNull(model, "model");
        if (!Double.isFinite(elasticity) || elasticity <= 0.0) {
            throw new IllegalArgumentException(
                    bondId + ": elasticity magnitude must be positive and finite, got " + elasticity);
        }
        if (!Double.isFinite(baselineVolume) || baselineVolume <= 0.0) {
            throw new IllegalArgumentException(
                    bondId + ": baseline demand volume must be positive and finite, got " + baselineVolume);
        }
    }

    public DemandCurve curveAt(double referencePrice) {
        if (!Double.isFinite(referencePrice) || referencePrice <= 0.0) {
            throw new IllegalArgumentException(
                    bondId + ": reference price must be positive and finite, got " + referencePrice);
        }
        return switch (model) {
            case CONSTANT_ELASTICITY -> new ConstantElasticityDemand(
                    baselineVolume * Math.pow(referencePrice, elasticity), elasticity);
            case LINEAR -> new LinearDemand(
                    baselineVolume * (1.0 + elasticity), elasticity * baselineVolume / referencePrice);
        };
    }

    public boolean hasInteriorRevenueOptimum() {
        return model == Model.LINEAR;
    }
}
