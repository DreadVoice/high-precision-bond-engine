package com.yubi.bondengine.conventions;

import java.util.Locale;

/**
 * How the fractional first coupon period is discounted.
 *
 * <p>Two conventions disagree, and the disagreement is invisible on a coupon
 * date. Writing the dirty price over remaining flows {@code CF_k} at periodic
 * rate {@code i = y/f}, with {@code w} the unelapsed fraction of the current
 * period:
 *
 * <p>{@code COMPOUNDED} compounds the fractional period like any other, which
 * is the general market and textbook form:
 * {@code D = sum CF_k / (1+i)^(w + k - 1)}.
 *
 * <p>{@code SIMPLE} discounts the fractional period with simple interest and
 * compounds only the whole periods behind it, which is what 31 CFR Part 356
 * Appendix B prescribes for US Treasury notes and bonds:
 * {@code D = [ sum CF_k / (1+i)^(k-1) ] / (1 + i*w)}.
 *
 * <p>At {@code w = 1} the two are algebraically identical, so the par
 * invariant, the price/yield round trip and every settlement-on-a-coupon-date
 * test pass under either. They diverge mid-period, by up to roughly 0.008 per
 * 100 on a thirty-year bond, and only the SIMPLE form reproduces Treasury's
 * published auction prices. Picking the wrong one is therefore a defect that a
 * suite built around coupon dates cannot see, which is why this is an explicit
 * convention on the term sheet rather than a hardcoded choice.
 */
public enum StubDiscounting {

    COMPOUNDED,
    SIMPLE;

    public static StubDiscounting of(String raw) {
        if (raw == null || raw.isBlank()) {
            return COMPOUNDED;
        }
        String key = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (key) {
            case "COMPOUNDED", "COMPOUND", "TEXTBOOK", "MARKET" -> COMPOUNDED;
            case "SIMPLE", "SIMPLE_FIRST_PERIOD", "TREASURY", "APPENDIX_B", "APPB", "US_TREASURY" -> SIMPLE;
            default -> throw new IllegalArgumentException(
                    "unknown stub discounting convention '" + raw + "'; expected COMPOUNDED or SIMPLE");
        };
    }

    public boolean isSimple() {
        return this == SIMPLE;
    }
}
