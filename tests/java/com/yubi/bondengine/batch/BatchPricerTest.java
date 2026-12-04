package com.yubi.bondengine.batch;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Equivalence of the fast path and the reference path.
 *
 * <p>This is the test that makes the throughput claim meaningful. The
 * struct-of-arrays batch pricer exists only to be faster than the obvious
 * per-bond loop; if the two disagree, the speed is worthless. So the fast
 * path is never trusted on its own: it is pinned to BondPricer across
 * randomised portfolios.
 */
class BatchPricerTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 6, 15);

    @Test
    @DisplayName("INVARIANT: the vectorised batch path matches the per-bond reference to 1e-12")
    void vectorisedMatchesReference() {
        Random random = new Random(1337L);
        List<TermSheet> portfolio = randomPortfolio(random, 250);
        double[] yields = new double[portfolio.size()];
        for (int i = 0; i < yields.length; i++) {
            yields[i] = 0.005 + random.nextDouble() * 0.15;
        }

        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);
        double[] fast = BatchPricer.priceVectorised(batch, yields);
        double[] reference = BatchPricer.priceReference(portfolio, SETTLEMENT, yields);

        assertEquals(reference.length, fast.length);
        for (int i = 0; i < fast.length; i++) {
            assertEquals(reference[i], fast[i], Math.abs(reference[i]) * 1e-12,
                    "batch and reference disagree for " + portfolio.get(i).id());
        }
    }

    @Test
    @DisplayName("batch clean prices match the reference clean prices")
    void cleanPricesMatchReference() {
        Random random = new Random(99L);
        List<TermSheet> portfolio = randomPortfolio(random, 60);
        double[] yields = new double[portfolio.size()];
        for (int i = 0; i < yields.length; i++) {
            yields[i] = 0.01 + random.nextDouble() * 0.1;
        }

        double[] clean = BatchPricer.cleanPrices(BondBatch.of(portfolio, SETTLEMENT), yields);
        for (int i = 0; i < clean.length; i++) {
            double expected = BondPricer.cleanPriceFromYield(portfolio.get(i), SETTLEMENT, yields[i]);
            assertEquals(expected, clean[i], Math.abs(expected) * 1e-12);
        }
    }

    @Test
    @DisplayName("repricing the same batch twice gives bit-identical results")
    void batchRepricingIsDeterministic() {
        Random random = new Random(7L);
        List<TermSheet> portfolio = randomPortfolio(random, 40);
        double[] yields = new double[portfolio.size()];
        for (int i = 0; i < yields.length; i++) {
            yields[i] = 0.04 + random.nextDouble() * 0.05;
        }

        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);
        assertArrayEquals(BatchPricer.priceVectorised(batch, yields),
                BatchPricer.priceVectorised(batch, yields),
                "identical inputs must produce bit-identical outputs");
    }

    @Test
    @DisplayName("the batch preserves input order and cash flow offsets")
    void batchPreservesOrderAndOffsets() {
        Random random = new Random(5L);
        List<TermSheet> portfolio = randomPortfolio(random, 30);
        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);

        assertEquals(portfolio.size(), batch.size());
        for (int i = 0; i < portfolio.size(); i++) {
            assertEquals(portfolio.get(i).id(), batch.id(i), "batch order must follow input order");
        }
        assertTrue(batch.cashFlowCount() >= batch.size(),
                "every bond contributes at least one remaining cash flow");
    }

    @Test
    @DisplayName("a mismatched yield vector is rejected rather than read out of bounds")
    void mismatchedYieldVectorRejected() {
        List<TermSheet> portfolio = randomPortfolio(new Random(3L), 5);
        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);
        assertThrows(IllegalArgumentException.class,
                () -> BatchPricer.priceVectorised(batch, new double[3]));
    }

    private static final Frequency[] FREQUENCIES = {
            Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY
    };
    private static final String[] DAY_COUNTS = {
            "ACT/ACT", "ACT/360", "ACT/365F", "30/360", "30/360US", "30E/360"
    };

    private static List<TermSheet> randomPortfolio(Random random, int n) {
        List<TermSheet> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            LocalDate issue = LocalDate.of(2020 + random.nextInt(6), 1 + random.nextInt(12), 1 + random.nextInt(28));
            LocalDate maturity = SETTLEMENT.plusMonths(6L + random.nextInt(300));
            if (random.nextInt(10) == 0) {
                out.add(TermSheet.zeroCoupon("Z" + i, issue, maturity,
                        DayCount.of(DAY_COUNTS[random.nextInt(DAY_COUNTS.length)]), 100.0));
            } else {
                out.add(TermSheet.regular("B" + i, issue, maturity,
                        0.005 + random.nextDouble() * 0.14,
                        FREQUENCIES[random.nextInt(FREQUENCIES.length)],
                        DayCount.of(DAY_COUNTS[random.nextInt(DAY_COUNTS.length)]), 1000.0));
            }
        }
        return List.copyOf(out);
    }
}
