package com.yubi.bondengine.bench;

import com.yubi.bondengine.batch.BatchPricer;
import com.yubi.bondengine.batch.BondBatch;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Throughput benchmarks for the pricing paths.
 *
 * <p>JMH rather than a hand-rolled timing loop, for three reasons that all
 * matter here: it forks a fresh JVM so one benchmark's profile does not
 * pollute the next, it runs warmup iterations so measurements reflect
 * C2-compiled code rather than the interpreter, and Blackhole stops the
 * optimiser deleting work whose result nobody reads. A loop around
 * System.nanoTime gets all three wrong and typically reports numbers that
 * are wrong by an order of magnitude in whichever direction flatters the
 * author.
 *
 * <p>The figures quoted in SUBMISSION.md come from here, not from the
 * indicative number the CLI prints.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(value = 2, jvmArgs = {"-Xms512m", "-Xmx512m"})
@State(Scope.Benchmark)
public class PricingBenchmark {

    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 6, 15);

    @Param({"10", "1000", "100000"})
    public int portfolioSize;

    private List<TermSheet> portfolio;
    private BondBatch batch;
    private double[] yields;

    @Setup
    public void setup() {
        Random random = new Random(42L);
        portfolio = new ArrayList<>(portfolioSize);
        for (int i = 0; i < portfolioSize; i++) {
            LocalDate issue = LocalDate.of(2020 + random.nextInt(6), 1 + random.nextInt(12), 1 + random.nextInt(28));
            LocalDate maturity = SETTLEMENT.plusMonths(6L + random.nextInt(300));
            portfolio.add(TermSheet.regular("B" + i, issue, maturity,
                    0.005 + random.nextDouble() * 0.14,
                    Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0));
        }
        batch = BondBatch.of(portfolio, SETTLEMENT);
        yields = new double[portfolioSize];
        for (int i = 0; i < portfolioSize; i++) {
            yields[i] = 0.02 + random.nextDouble() * 0.1;
        }
    }

    @Benchmark
    public void batchVectorised(Blackhole bh) {
        bh.consume(BatchPricer.priceVectorised(batch, yields));
    }

    @Benchmark
    public void perBondReference(Blackhole bh) {
        bh.consume(BatchPricer.priceReference(portfolio, SETTLEMENT, yields));
    }

    @Benchmark
    public void yieldFromPrice(Blackhole bh) {

        TermSheet ts = portfolio.get(0);
        bh.consume(BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, 98.5));
    }
}
