package com.yubi.bondengine.io;

import java.util.Locale;
import java.util.Objects;

/**
 * A market observation for one instrument: either a yield or a clean price.
 *
 * <p>Modelled as an explicit quote type rather than two nullable columns, so
 * the question of which side of the price/yield relationship was observed is
 * answered by the data and not inferred by the engine.
 */
public record MarketQuote(String bondId, QuoteType type, double value) {

    public enum QuoteType {
        YIELD,
        CLEAN_PRICE;

        public static QuoteType of(String code) {
            String c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
            return switch (c) {
                case "YIELD", "YTM", "Y" -> YIELD;
                case "CLEAN_PRICE", "PRICE", "CLEAN", "P" -> CLEAN_PRICE;
                default -> throw new IllegalArgumentException("Unknown quote type: " + code);
            };
        }
    }

    private static final double MAX_ABS_YIELD = 1.0;
    private static final double MIN_CLEAN_PRICE = 1.0;
    private static final double MAX_CLEAN_PRICE = 1000.0;

    public MarketQuote {
        Objects.requireNonNull(bondId, "bondId");
        Objects.requireNonNull(type, "type");
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(bondId + ": quote value must be finite, got " + value);
        }
        if (type == QuoteType.CLEAN_PRICE && value <= 0.0) {
            throw new IllegalArgumentException(bondId + ": clean price must be positive, got " + value);
        }
        if (type == QuoteType.YIELD && Math.abs(value) > MAX_ABS_YIELD) {
            throw new IllegalArgumentException(bondId + ": yield quote " + value + " exceeds "
                    + MAX_ABS_YIELD + " in magnitude; yields are decimal fractions, so 3.4 percent"
                    + " is 0.034 and not 3.4");
        }
        if (type == QuoteType.CLEAN_PRICE && (value < MIN_CLEAN_PRICE || value > MAX_CLEAN_PRICE)) {
            throw new IllegalArgumentException(bondId + ": clean price " + value + " is outside ["
                    + MIN_CLEAN_PRICE + ", " + MAX_CLEAN_PRICE + "]; prices are quoted per 100 of"
                    + " face, so par is 100 and not 1");
        }
    }
}
