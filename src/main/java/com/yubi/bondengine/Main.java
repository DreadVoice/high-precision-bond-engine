package com.yubi.bondengine;

import com.yubi.bondengine.batch.BatchPricer;
import com.yubi.bondengine.batch.BondBatch;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandSpec;
import com.yubi.bondengine.io.AmortizationCsvLoader;
import com.yubi.bondengine.io.CouponScheduleCsvLoader;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Command-line entry point.
 *
 * <p>The valuation date is a required argument. It is never defaulted to the
 * system clock, because a valuation that silently depends on when it was run
 * cannot be reproduced during an audit, and reproducibility is the engine's
 * headline invariant.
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

        List<TermSheet> termSheets = TermSheetCsvLoader.load(termSheetPath);
        if (opts.containsKey("coupon-schedule")) {
            termSheets = CouponScheduleCsvLoader.attach(termSheets, Path.of(opts.get("coupon-schedule")));
        }
        if (opts.containsKey("amortization")) {
            termSheets = AmortizationCsvLoader.attach(termSheets, Path.of(opts.get("amortization")));
        }
        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(marketDataPath);

        System.out.printf(Locale.ROOT,
                "Yubi Bond Pricing Engine%n  valuation date : %s%n  instruments    : %d%n  quotes         : %d%n%n",
                valuationDate, termSheets.size(), quotes.size());

        List<PricingResult> results = new ArrayList<>(termSheets.size());
        List<TermSheet> priced = new ArrayList<>(termSheets.size());

        for (TermSheet ts : termSheets) {
            MarketQuote quote = quotes.get(ts.id());
            if (quote == null) {
                throw new IllegalArgumentException("no market quote for instrument '" + ts.id() + "'");
            }
            PricingResult result = switch (quote.type()) {
                case YIELD -> BondPricer.priceFromYield(ts, valuationDate, quote.value());
                case CLEAN_PRICE -> BondPricer.priceFromCleanPrice(ts, valuationDate, quote.value());
            };
            results.add(result);
            priced.add(ts);
        }

        List<DemandAnalysis> demand = analyseDemand(opts, priced, results);

        printTable(results);
        if (!demand.isEmpty()) {
            printDemandTable(demand);
        }
        verifyInvariants(priced, results, valuationDate);
        reportThroughput(priced, valuationDate, results);

        Path jsonPath = outDir.resolve("valuations.json");
        Path htmlPath = outDir.resolve("report.html");
        JsonResultWriter.write(jsonPath, results, demand);
        HtmlReportWriter.write(htmlPath, valuationDate, priced, results, demand);

        System.out.printf(Locale.ROOT, "%nwrote %s%nwrote %s%n", jsonPath, htmlPath);
        return EXIT_OK;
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

    private static void reportThroughput(List<TermSheet> sheets, LocalDate valuation, List<PricingResult> results) {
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

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                throw new IllegalArgumentException("unexpected argument '" + a + "'; options start with --");
            }
            String key = a.substring(2);
            if (key.equals("help")) {
                opts.put("help", "true");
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
                                            [--elasticity <csv>]

                Options:
                  --termsheets      <path>  CSV of instrument term sheets (required)
                  --marketdata      <path>  CSV of market quotes (required)
                  --valuation-date  <date>  ISO-8601 settlement date (required, never defaulted)
                  --coupon-schedule <path>  CSV of step-up coupon steps (optional)
                  --amortization    <path>  CSV of principal repayment tranches (optional)
                  --elasticity      <path>  CSV of placement demand per instrument (optional)
                  --out             <dir>   Output directory, default 'out'
                  --help                    Print this message

                Outputs:
                  <out>/valuations.json     Full valuations, cash-flow schedules and demand analysis
                  <out>/report.html         Self-contained report with price/yield charts
                """);
    }
}
