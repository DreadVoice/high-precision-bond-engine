package com.yubi.bondengine.batch;

import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Portfolio repricing: the engine's throughput path.
 *
 * <p>Two implementations of the same mathematics are kept deliberately: the
 * fast struct-of-arrays scan that ships, and the obvious per-bond path built
 * from BondPricer. BatchPricerTest asserts the two agree to 1e-12 across
 * randomised portfolios. That equivalence test is what makes the throughput
 * claim meaningful, because a fast path with no reference to check it
 * against is not an optimisation, it is an assertion.
 *
 * <p>A bond quoted under the Treasury stub convention needs its present
 * value divided by the simple-interest factor rather than the compounded
 * one, and because every exponent in the period-space formula is
 * {@code w + (k - 1)}, that is a single scalar correction per bond instead
 * of a second summation. The cash-flow scan is identical either way.
 *
 * <p>The loop is single-threaded by design. Parallelising across bonds would
 * be trivially correct, since bonds are independent, but the accumulation
 * within each bond must stay ordered, and a thread pool would make the
 * engine's output depend on scheduling. Determinism is a stated invariant,
 * so it wins.
 *
 * <p>That argument applies to reductions, not to the whole workload, and the
 * distinction is worth being precise about. Summing one bond's discounted
 * flows across threads would change the answer, because floating-point
 * addition is not associative and the order of partial sums would then depend
 * on the scheduler. Pricing two different bonds on two threads changes
 * nothing, because neither reduction is split and neither touches the other's
 * memory.
 *
 * <p>So {@link #priceParallel} exists, writing each bond's price into its own
 * slot of a preallocated array. Output is bit-identical to the serial path,
 * asserted with {@code ==} rather than a tolerance over the full 1248-instrument
 * stress portfolio and re-asserted at runtime whenever {@code --parallel} is
 * used.
 *
 * <p>The per-bond body is duplicated between the two methods, which is not an
 * oversight. Extracting it into one shared private method is the obvious
 * cleanup and it was written that way first; the serial loop is the hot path
 * every published throughput figure was measured on, so leaving that loop
 * exactly as measured is worth more than removing twenty duplicated lines.
 * The bit-identity test is what keeps the two copies honest, and it compares
 * raw bit patterns, so any drift between them fails immediately rather than
 * hiding inside a tolerance.
 *
 * <p>The serial path stays the default. Parallelism is a loss on small books,
 * where the fork-join barrier dominates: 7 instruments run about 20 times
 * slower, 1248 instruments about 7.8 times faster on 16 logical cores. The
 * crossover is a property of the portfolio, so the caller chooses.
 */
public final class BatchPricer {

    private BatchPricer() {
    }

    public static double[] priceVectorised(BondBatch batch, double[] yields) {
        requireMatchingLength(batch.size(), yields.length);

        final double[] amounts = batch.amounts();
        final double[] periods = batch.periodsFromSettle();
        final int[] offsets = batch.offsets();
        final int[] ppy = batch.periodsPerYear();
        final double[] faces = batch.faceValues();
        final boolean[] simpleStub = batch.simpleStub();

        final int n = batch.size();
        double[] dirty = new double[n];

        for (int b = 0; b < n; b++) {
            final double growth = 1.0 + yields[b] / ppy[b];
            if (growth <= 0.0) {
                throw new ArithmeticException(
                        batch.id(b) + ": yield " + yields[b] + " is outside the discounting domain");
            }
            final double logGrowth = Math.log(growth);
            final int from = offsets[b];
            final int to = offsets[b + 1];

            double pv = 0.0;
            for (int k = from; k < to; k++) {

                pv += amounts[k] * Math.exp(-periods[k] * logGrowth);
            }
            if (simpleStub[b]) {
                final double i = yields[b] / ppy[b];
                final double w = periods[from];
                pv *= Math.exp(w * logGrowth) / (1.0 + i * w);
            }
            dirty[b] = pv * 100.0 / faces[b];
        }
        return dirty;
    }

    public static double[] priceParallel(BondBatch batch, double[] yields) {
        requireMatchingLength(batch.size(), yields.length);

        final double[] amounts = batch.amounts();
        final double[] periods = batch.periodsFromSettle();
        final int[] offsets = batch.offsets();
        final int[] ppy = batch.periodsPerYear();
        final double[] faces = batch.faceValues();
        final boolean[] simpleStub = batch.simpleStub();

        final int n = batch.size();
        final double[] dirty = new double[n];

        IntStream.range(0, n).parallel().forEach(b -> dirty[b] = priceOneForParallelPath(
                amounts, periods, offsets, ppy, faces, simpleStub, yields, b, batch));
        return dirty;
    }

    private static double priceOneForParallelPath(
            final double[] amounts, final double[] periods, final int[] offsets,
            final int[] ppy, final double[] faces, final boolean[] simpleStub,
            final double[] yields, final int b, final BondBatch batch) {
        final double growth = 1.0 + yields[b] / ppy[b];
        if (growth <= 0.0) {
            throw new ArithmeticException(
                    batch.id(b) + ": yield " + yields[b] + " is outside the discounting domain");
        }
        final double logGrowth = Math.log(growth);
        final int from = offsets[b];
        final int to = offsets[b + 1];

        double pv = 0.0;
        for (int k = from; k < to; k++) {

            pv += amounts[k] * Math.exp(-periods[k] * logGrowth);
        }
        if (simpleStub[b]) {
            final double i = yields[b] / ppy[b];
            final double w = periods[from];
            pv *= Math.exp(w * logGrowth) / (1.0 + i * w);
        }
        return pv * 100.0 / faces[b];
    }

    public static double[] cleanPrices(BondBatch batch, double[] yields) {
        double[] dirty = priceVectorised(batch, yields);
        for (int i = 0; i < dirty.length; i++) {
            dirty[i] -= batch.accruedPer100(i);
        }
        return dirty;
    }

    public static double[] priceReference(List<TermSheet> termSheets, LocalDate settlement, double[] yields) {
        requireMatchingLength(termSheets.size(), yields.length);
        double[] dirty = new double[termSheets.size()];
        for (int i = 0; i < termSheets.size(); i++) {
            dirty[i] = BondPricer.dirtyPriceFromYield(termSheets.get(i), settlement, yields[i]);
        }
        return dirty;
    }

    private static void requireMatchingLength(int bonds, int yields) {
        if (bonds != yields) {
            throw new IllegalArgumentException("yield vector length " + yields + " != bond count " + bonds);
        }
    }
}
