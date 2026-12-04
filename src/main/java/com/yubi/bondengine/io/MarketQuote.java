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

    public MarketQuote {
        Objects.requireNonNull(bondId, "bondId");
        Objects.requireNonNull(type, "type");
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(bondId + ": quote value must be finite, got " + value);
        }
        if (type == QuoteType.CLEAN_PRICE && value <= 0.0) {
            throw new IllegalArgumentException(bondId + ": clean price must be positive, got " + value);
        }
    }
}
