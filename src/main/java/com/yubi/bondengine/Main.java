package com.yubi.bondengine;

import com.yubi.bondengine.batch.BatchPricer;
import com.yubi.bondengine.batch.BondBatch;
import com.yubi.bondengine.domain.CurveValuation;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandSpec;
import com.yubi.bondengine.io.AmortizationCsvLoader;
import com.yubi.bondengine.io.CouponScheduleCsvLoader;
import com.yubi.bondengine.io.CurveCsvLoader;
import com.yubi.bondengine.io.ElasticityCsvLoader;
import com.yubi.bondengine.io.HtmlReportWriter;
import com.yubi.bondengine.io.JsonResultWriter;
import com.yubi.bondengine.io.MarketDataCsvLoader;
import com.yubi.bondengine.io.MarketQuote;
import com.yubi.bondengine.io.TermSheetCsvLoader;
import com.yubi.bondengine.pricing.BondPricer;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Command-line entry point.
 *
 * <p>The valuation date is a required argument. It is never defaulted to the
 * system clock, because a valuation that silently depends on when it was run
 * cannot be reproduced during an audit, and reproducibility is the engine's
 * headline invariant.
 *
 * <p>{@code --parallel} prices instruments concurrently. It is opt-in and off
 * by default, and the thing to understand about it is that it is not a
 * trade of determinism for speed. Instruments are independent and each result
 * lands in its own slot of a preallocated array, so output order and every
 * digit of every figure are unchanged: the golden hash over
 * {@code valuations.json} is identical either way, which is the check worth
 * running rather than taking this paragraph on trust. What stays serial is the
 * reduction inside a single bond, where floating-point addition is not
 * associative and splitting the sum genuinely would make the answer depend on
 * the scheduler.
 */
public final class Main {

    private static final int EXIT_OK = 0;
    private static final int EXIT_FAILURE = 1;
    private static final int EXIT_USAGE = 2;

    private Main() {
    }

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(EXIT_USAGE);
        } catch (Exception e) {
            System.err.println("failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            System.exit(EXIT_FAILURE);
        }
    }

    static int run(String[] args) {
        Map<String, String> opts = parseArgs(args);
        if (opts.containsKey("help") || args.length == 0) {
            printUsage();
            return EXIT_OK;
        }

        Path termSheetPath = Path.of(require(opts, "termsheets"));
        Path marketDataPath = Path.of(require(opts, "marketdata"));
        LocalDate valuationDate = parseDate(require(opts, "valuation-date"));
        Path outDir = Path.of(opts.getOrDefault("out", "out"));
        boolean parallel = opts.containsKey("parallel");

        List<TermSheet> termSheets = TermSheetCsvLoader.load(termSheetPath);
        if (opts.containsKey("coupon-schedule")) {
            termSheets = CouponScheduleCsvLoader.attach(termSheets, Path.of(opts.get("coupon-schedule")));
        }
        if (opts.containsKey("amortization")) {
            termSheets = AmortizationCsvLoader.attach(termSheets, Path.of(opts.get("amortization")));
        }
        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(marketDataPath);

        System.out.printf(Locale.ROOT,
                "Yubi Bond Pricing Engine%n  valuation date : %s%n  instruments    : %d%n"
                        + "  quotes         : %d%n  mode           : %s%n%n",
                valuationDate, termSheets.size(), quotes.size(),
                parallel ? "parallel across instruments" : "serial");

        for (TermSheet ts : termSheets) {
            if (!quotes.containsKey(ts.id())) {
                throw new IllegalArgumentException("no market quote for instrument '" + ts.id() + "'");
            }
        }

        final List<TermSheet> priced = List.copyOf(termSheets);
        final PricingResult[] slots = new PricingResult[priced.size()];
        if (parallel) {
            IntStream.range(0, priced.size()).parallel()
                    .forEach(i -> slots[i] = price(priced.get(i), quotes, valuationDate));
        } else {
            for (int i = 0; i < priced.size(); i++) {
                slots[i] = price(priced.get(i), quotes, valuationDate);
            }
        }
        List<PricingResult> results = List.of(slots);

        List<DemandAnalysis> demand = analyseDemand(opts, priced, results);
        List<CurveValuation> curve = analyseCurve(opts, priced, results, valuationDate);

        printTable(results);
        if (!demand.isEmpty()) {
            printDemandTable(demand);
        }
        if (!curve.isEmpty()) {
            printCurveTable(curve);
        }
        verifyInvariants(priced, results, valuationDate);
        if (opts.containsKey("benchmark")) {
            reportThroughput(priced, valuationDate, results, parallel);
        }

        Path jsonPath = outDir.resolve("valuations.json");
        Path htmlPath = outDir.resolve("report.html");
        JsonResultWriter.write(jsonPath, results, demand, curve);
        HtmlReportWriter.write(htmlPath, valuationDate, priced, results, demand, curve,
                !opts.containsKey("static-report"));

        System.out.printf(Locale.ROOT, "%nwrote %s%nwrote %s%n", jsonPath, htmlPath);
        return EXIT_OK;
    }

    private static PricingResult price(TermSheet ts, Map<String, MarketQuote> quotes, LocalDate valuationDate) {
        MarketQuote quote = quotes.get(ts.id());
        return switch (quote.type()) {
            case YIELD -> BondPricer.priceFromYield(ts, valuationDate, quote.value());
            case CLEAN_PRICE -> BondPricer.priceFromCleanPrice(ts, valuationDate, quote.value());
        };
    }

    private static List<DemandAnalysis> analyseDemand(Map<String, String> opts,
                                                      List<TermSheet> priced,
                                                      List<PricingResult> results) {
        if (!opts.containsKey("elasticity")) {
            return List.of();
        }
        List<String> ids = new ArrayList<>(priced.size());
        for (TermSheet ts : priced) {
            ids.add(ts.id());
        }
        Map<String, DemandSpec> specs =
                ElasticityCsvLoader.loadFor(Path.of(opts.get("elasticity")), ids);

        List<DemandAnalysis> out = new ArrayList<>(results.size());
        for (PricingResult r : results) {
            DemandSpec spec = specs.get(r.bondId());
            if (spec != null) {
                out.add(DemandAnalysis.of(spec, r.cleanPrice()));
            }
        }
        return List.copyOf(out);
    }

    private static List<CurveValuation> analyseCurve(Map<String, String> opts,
                                                     List<TermSheet> priced,
                                                     List<PricingResult> results,
                                                     LocalDate valuationDate) {
        if (!opts.containsKey("curve")) {
            return List.of();
        }
        Path path = Path.of(opts.get("curve"));
        Map<String, CurveCsvLoader.MarketCurve> curves = CurveCsvLoader.load(path);
        CurveCsvLoader.MarketCurve selected = selectCurve(curves, opts.get("curve-currency"), path);
        warnOnStaleCurve(selected, valuationDate);

        List<CurveValuation> out = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            TermSheet ts = priced.get(i);
            PricingResult quoted = results.get(i);
            double curveDirty = BondPricer.dirtyPriceFromCurve(ts, valuationDate, selected.curve());
            double impliedYield = BondPricer.yieldFromDirtyPrice(ts, valuationDate, curveDirty);
            out.add(CurveValuation.of(selected.currency(), selected.asOf(), quoted, curveDirty, impliedYield));
        }
        return List.copyOf(out);
    }

    private static void warnOnStaleCurve(CurveCsvLoader.MarketCurve curve, LocalDate valuationDate) {
        long days = Math.abs(ChronoUnit.DAYS.between(curve.asOf(), valuationDate));
        if (days <= CurveCsvLoader.MAX_OBSERVATION_SPREAD_DAYS) {
            return;
        }
        System.err.printf(Locale.ROOT,
                "warning: the %s curve is as of %s but the valuation date is %s, %d days apart. "
                        + "Curve-discounted prices below are what those flows were worth on the curve "
                        + "date, not on the valuation date. The gap is recorded as curveAsOf in "
                        + "valuations.json.%n",
                curve.currency(), curve.asOf(), valuationDate, days);
    }

    private static CurveCsvLoader.MarketCurve selectCurve(Map<String, CurveCsvLoader.MarketCurve> curves,
                                                          String requested, Path path) {
        if (requested != null && !requested.isBlank()) {
            String key = requested.trim().toUpperCase(Locale.ROOT);
            CurveCsvLoader.MarketCurve found = curves.get(key);
            if (found == null) {
                throw new IllegalArgumentException(path + ": no curve for currency '" + key
                        + "'; the file carries " + curves.keySet());
            }
            return found;
        }
        if (curves.size() == 1) {
            return curves.values().iterator().next();
        }
        throw new IllegalArgumentException(path + ": the file carries " + curves.size()
                + " currencies " + curves.keySet()
                + " and term sheets do not name one, so select the curve with --curve-currency");
    }

    private static void printCurveTable(List<CurveValuation> curve) {
        CurveValuation first = curve.get(0);
        System.out.printf(Locale.ROOT,
                "%ncurve-discounted valuation against quotes (%s curve as of %s)%n",
                first.currency(), first.curveAsOf());
        System.out.printf(Locale.ROOT, "%-14s %12s %12s %10s %10s %12s %10s%n",
                "INSTRUMENT", "CURVE CLEAN", "QUOTED CLEAN", "BASIS", "CURVE YTM", "QUOTED YTM", "SPREAD BP");
        System.out.println("-".repeat(88));
        for (CurveValuation c : curve) {
            System.out.printf(Locale.ROOT, "%-14s %12.6f %12.6f %10.6f %10.4f %12.4f %10.2f%n",
                    truncate(c.bondId(), 14), c.curveCleanPrice(), c.quotedCleanPrice(), c.basisPer100(),
                    c.curveImpliedYield() * 100.0, c.quotedYield() * 100.0, c.spreadBasisPoints());
        }
        System.out.println("A positive spread means the instrument is quoted cheap to the curve. "
                + "Each flow is discounted at its own tenor, so this is not a parallel shift.");
    }

    private static void printDemandTable(List<DemandAnalysis> demand) {
        System.out.printf(Locale.ROOT, "%n%-14s %-20s %10s %10s %18s %16s%n",
                "INSTRUMENT", "DEMAND MODEL", "OFFER", "ELASTICITY", "REVENUE AT OFFER", "REVENUE-MAX");
        System.out.println("-".repeat(93));
        for (DemandAnalysis d : demand) {
            String best = d.interiorRevenueOptimum()
                    ? String.format(Locale.ROOT, "%16.4f", d.revenueMaximisingPrice())
                    : String.format(Locale.ROOT, "%16s", "none, monotone");
            System.out.printf(Locale.ROOT, "%-14s %-20s %10.6f %10.4f %18.0f %s%n",
                    truncate(d.bondId(), 14), d.model().name(), d.offerPrice(), d.elasticity(),
                    d.revenueAtOffer(), best);
        }
    }

    private static void printTable(List<PricingResult> results) {
        System.out.printf(Locale.ROOT, "%-14s %12s %10s %12s %9s %8s %8s %10s %9s %7s%n",
                "INSTRUMENT", "CLEAN", "ACCRUED", "DIRTY", "YTM %", "MAC.DUR", "MOD.DUR", "DV01", "CONVEX", "WAL");
        System.out.println("-".repeat(112));
        for (PricingResult r : results) {
            System.out.printf(Locale.ROOT, "%-14s %12.6f %10.6f %12.6f %9.4f %8.4f %8.4f %10.6f %9.4f %7.4f%n",
                    truncate(r.bondId(), 14), r.cleanPrice(), r.accruedInterest(), r.dirtyPrice(),
                    r.yieldToMaturity() * 100.0, r.macaulayDuration(), r.modifiedDuration(),
                    r.dv01(), r.convexity(), r.weightedAverageLife());
        }
    }

    private static void verifyInvariants(List<TermSheet> sheets, List<PricingResult> results, LocalDate valuation) {
        int checked = 0;
        for (int i = 0; i < sheets.size(); i++) {
            TermSheet ts = sheets.get(i);
            PricingResult r = results.get(i);

            r.assertPriceIdentity(BondPricer.ROUND_TRIP_TOLERANCE);

            double recoveredYield = BondPricer.yieldFromCleanPrice(ts, valuation, r.cleanPrice());
            if (Math.abs(recoveredYield - r.yieldToMaturity()) > 1e-9) {
                throw new AssertionError(ts.id() + ": price/yield round trip broke, "
                        + recoveredYield + " != " + r.yieldToMaturity());
            }

            double up = BondPricer.cleanPriceFromYield(ts, valuation, r.yieldToMaturity() + 0.0025);
            double down = BondPricer.cleanPriceFromYield(ts, valuation, r.yieldToMaturity() - 0.0025);
            if (!(up < r.cleanPrice() && r.cleanPrice() < down)) {
                throw new AssertionError(ts.id() + ": price is not strictly decreasing in yield");
            }
            checked++;
        }
        System.out.printf(Locale.ROOT,
                "%ninvariants verified on %d instrument(s): clean+accrued==dirty, "
                        + "price/yield round trip < 1e-9, price strictly decreasing in yield%n",
                checked);
    }

    private static void reportThroughput(List<TermSheet> sheets, LocalDate valuation,
                                         List<PricingResult> results, boolean parallel) {
        BondBatch batch = BondBatch.of(sheets, valuation);
        double[] yields = new double[results.size()];
        for (int i = 0; i < results.size(); i++) {
            yields[i] = results.get(i).yieldToMaturity();
        }

        int warmup = 20_000;
        int measured = 100_000;
        double sink = 0.0;
        for (int i = 0; i < warmup; i++) {
            sink += BatchPricer.priceVectorised(batch, yields)[0];
        }

        long start = System.nanoTime();
        for (int i = 0; i < measured; i++) {
            sink += BatchPricer.priceVectorised(batch, yields)[0];
        }
        long elapsed = System.nanoTime() - start;

        long valuations = (long) measured * batch.size();
        double perValuation = elapsed / (double) valuations;

        if (parallel) {
            reportParallelThroughput(batch, yields, warmup, measured, valuations, elapsed);
        }
        System.out.printf(Locale.ROOT,
                "batch repricing (indicative, see benchmarks/ for JMH figures):%n"
                        + "  %d bonds x %d cash flows, %,d valuations in %.3f s%n"
                        + "  %.1f ns per bond valuation, %,.0f valuations/sec%n",
                batch.size(), batch.cashFlowCount(), valuations, elapsed / 1e9,
                perValuation, valuations / (elapsed / 1e9));

        if (sink == Double.MIN_VALUE) {

            System.out.println("sink " + sink);
        }
    }

    private static void reportParallelThroughput(BondBatch batch, double[] yields, int warmup,
                                                 int measured, long valuations, long serialElapsed) {
        double[] serial = BatchPricer.priceVectorised(batch, yields);
        double[] concurrent = BatchPricer.priceParallel(batch, yields);
        for (int i = 0; i < serial.length; i++) {
            if (Double.doubleToLongBits(serial[i]) != Double.doubleToLongBits(concurrent[i])) {
                throw new AssertionError(batch.id(i) + ": parallel repricing is not bit-identical to serial, "
                        + concurrent[i] + " against " + serial[i]);
            }
        }

        double sink = 0.0;
        for (int i = 0; i < warmup; i++) {
            sink += BatchPricer.priceParallel(batch, yields)[0];
        }
        long start = System.nanoTime();
        for (int i = 0; i < measured; i++) {
            sink += BatchPricer.priceParallel(batch, yields)[0];
        }
        long elapsed = System.nanoTime() - start;
        if (sink == Double.MIN_VALUE) {
            System.out.println("sink " + sink);
        }

        System.out.printf(Locale.ROOT,
                "  parallel across %d cores: %,.0f valuations/sec, %.2fx serial, "
                        + "bit-identical on all %d instruments%n",
                Runtime.getRuntime().availableProcessors(),
                valuations / (elapsed / 1e9), serialElapsed / (double) elapsed, batch.size());
    }

    private static final Set<String> FLAGS =
            Set.of("help", "parallel", "static-report", "benchmark");

    private static final Set<String> VALUED_OPTIONS =
            Set.of("termsheets", "marketdata", "valuation-date", "out", "coupon-schedule",
                    "amortization", "elasticity", "curve");

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                throw new IllegalArgumentException("unexpected argument '" + a + "'; options start with --");
            }
            String key = a.substring(2);
            if (!FLAGS.contains(key) && !VALUED_OPTIONS.contains(key)) {
                throw new IllegalArgumentException("unknown option --" + key + "; run with --help"
                        + " for the supported options. A silently ignored option would produce a"
                        + " complete and plausible report with a whole section missing.");
            }
            if (FLAGS.contains(key)) {
                opts.put(key, "true");
                continue;
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("option --" + key + " requires a value");
            }
            opts.put(key, args[++i]);
        }
        return opts;
    }

    private static String require(Map<String, String> opts, String key) {
        String v = opts.get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("missing required option --" + key);
        }
        return v;
    }

    private static LocalDate parseDate(String v) {
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("--valuation-date must be ISO-8601 (YYYY-MM-DD), got '" + v + "'");
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "~";
    }

    private static void printUsage() {
        System.out.println("""
                Yubi High-Precision Bond Pricing Engine

                Usage:
                  java -jar bond-engine.jar --termsheets <csv> --marketdata <csv> \\
                                            --valuation-date <YYYY-MM-DD> [--out <dir>] \\
                                            [--coupon-schedule <csv>] [--amortization <csv>] \\
                                            [--elasticity <csv>] [--curve <csv>] [--parallel] \\
                                            [--static-report] [--benchmark]

                Options:
                  --termsheets      <path>  CSV of instrument term sheets (required)
                  --marketdata      <path>  CSV of market quotes (required)
                  --valuation-date  <date>  ISO-8601 settlement date (required, never defaulted)
                  --coupon-schedule <path>  CSV of step-up coupon steps (optional)
                  --amortization    <path>  CSV of principal repayment tranches (optional)
                  --elasticity      <path>  CSV of placement demand per instrument (optional)
                  --curve           <path>  CSV zero curve; values every instrument off the term
                                            structure as well as off its quote, and reports the
                                            basis and the yield spread between the two
                  --curve-currency  <ccy>   Which curve to use when the file carries several
                  --out             <dir>   Output directory, default 'out'
                  --parallel                Price instruments concurrently. Output is unchanged,
                                            bit for bit: instruments are independent and each
                                            result lands in its own slot. Reductions within a
                                            single bond stay serial, since float addition is not
                                            associative. Verify with the golden hash.
                  --benchmark               Measure and print repricing throughput. Off by
                                            default: it reprices the whole book 120,000 times,
                                            which dominates the runtime of an ordinary valuation
                                            and says nothing about this run's output.
                  --static-report           Write report.html with no script element at all.
                                            The interactive report is progressive enhancement
                                            over this exact document, so nothing in the tables
                                            or the charts is lost; what goes is row selection,
                                            sorting, filtering and the cash-flow drilldown.
                  --help                    Print this message

                Outputs:
                  <out>/valuations.json     Full valuations, cash-flow schedules and demand analysis
                  <out>/report.html         Self-contained interactive report. Click a row for
                                            that instrument's conventions, full-precision
                                            metrics, price/yield curve and cash-flow schedule.
                                            Opens from disk; no server and no network.

                Notes:
                  Sections appear in valuations.json only when their input was supplied, so a
                  run without --elasticity or --curve produces byte-identical output to before
                  those options existed.
                """);
    }
}
