package com.yubi.bondengine.stress;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Generates the out-of-sample stress portfolio as CSV.
 *
 * <p>The randomised tests that shipped first drew their instruments from a
 * comfortable region: day of month 1 to 28, no end-of-month roll, no
 * business day adjustment, no explicit stubs, no step-ups, no amortization.
 * They passed, and they would have passed on an engine that handled none of
 * those things. This generator populates the region they avoided: day of
 * month 29 to 31, February 29 at both ends, every day count, frequency and
 * business day convention, front and back stubs, step-up coupons,
 * amortizing principal, both stub discounting conventions, tenors from one
 * month to fifty years, coupons from a tenth of a basis point to 25 percent,
 * and yields through zero into negative territory.
 *
 * <p>Three cases are forced rather than sampled, because uniform sampling
 * essentially never produces them and each is a boundary where an off-by-one
 * lives: settlement exactly on a coupon date, where accrued interest is zero
 * and the first period is whole; maturity one day after settlement, where a
 * single flow remains; and February 29 on both ends with the end-of-month
 * roll on and off.
 *
 * <p>The output is CSV, read back through the production loaders, so the
 * stress set is data rather than another code path and a reviewer can point
 * the jar at it. The seed is fixed and {@code StressPortfolioTest} asserts
 * that the committed files are exactly what this class produces, so the data
 * cannot drift away from its generator.
 */
public final class StressPortfolioGenerator {

    public static final LocalDate VALUATION_DATE = LocalDate.of(2026, 6, 30);
    public static final long SEED = 20261205L;
    public static final int SAMPLED_COUNT = 1200;

    private static final String[] DAY_COUNTS =
            {"ACT/360", "ACT/365F", "30/360", "30/360US", "30E/360", "ACT/ACT"};
    private static final String[] FREQUENCIES = {"ANNUAL", "SEMI_ANNUAL", "QUARTERLY", "MONTHLY"};
    private static final String[] CONVENTIONS =
            {"NONE", "FOLLOWING", "MODIFIED_FOLLOWING", "PRECEDING"};
    private static final int[] DAYS_OF_MONTH = {1, 5, 15, 28, 29, 30, 31};

    private StressPortfolioGenerator() {
    }

    public record Instrument(
            String id,
            LocalDate issueDate,
            LocalDate maturityDate,
            double couponRate,
            String frequency,
            String dayCount,
            double faceValue,
            LocalDate firstCouponDate,
            LocalDate penultimateCouponDate,
            String businessDayConvention,
            boolean endOfMonth,
            String stubDiscounting,
            List<LocalDate> stepBoundaries,
            List<Double> stepRates,
            List<LocalDate> amortDates,
            List<Double> amortFractions,
            String quoteType,
            double quoteValue
    ) {
    }

    public record Rendered(String termSheets, String marketData, String couponSchedule, String amortization) {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: StressPortfolioGenerator <output-directory>");
        }
        Path dir = Path.of(args[0]);
        Files.createDirectories(dir);
        Rendered files = render(generate());
        Files.writeString(dir.resolve("termsheets.csv"), files.termSheets());
        Files.writeString(dir.resolve("marketdata.csv"), files.marketData());
        Files.writeString(dir.resolve("coupon-schedule.csv"), files.couponSchedule());
        Files.writeString(dir.resolve("amortization.csv"), files.amortization());
        System.out.println("wrote 4 files to " + dir.toAbsolutePath());
    }

    public static List<Instrument> generate() {
        Random rnd = new Random(SEED);
        List<Instrument> out = new ArrayList<>();
        out.addAll(forcedCouponDateSettlements());
        out.addAll(forcedNearMaturity());
        out.addAll(forcedLeapDay());
        for (int i = 0; i < SAMPLED_COUNT; i++) {
            out.add(sample(rnd, String.format(Locale.ROOT, "S%04d", i)));
        }
        return List.copyOf(out);
    }

    private static List<Instrument> forcedCouponDateSettlements() {
        List<Instrument> out = new ArrayList<>();
        int[] backMonths = {12, 24, 36, 60, 120};
        for (int k = 0; k < FREQUENCIES.length; k++) {
            for (int b = 0; b < backMonths.length; b++) {
                out.add(plain("CPN" + k + "_" + b,
                        VALUATION_DATE.minusMonths(backMonths[b]),
                        VALUATION_DATE.plusMonths(backMonths[b]),
                        0.045 + 0.01 * k, FREQUENCIES[k], DAY_COUNTS[(k + b) % DAY_COUNTS.length],
                        b % 2 == 0 ? "SIMPLE" : "COMPOUNDED", "YIELD", 0.02 + 0.015 * b));
            }
        }
        return out;
    }

    private static List<Instrument> forcedNearMaturity() {
        List<Instrument> out = new ArrayList<>();
        int[] daysLeft = {1, 2, 15, 31};
        for (int k = 0; k < FREQUENCIES.length; k++) {
            for (int d = 0; d < daysLeft.length; d++) {
                LocalDate maturity = VALUATION_DATE.plusDays(daysLeft[d]);
                out.add(plain("MAT" + k + "_" + d, maturity.minusMonths(60), maturity,
                        0.06, FREQUENCIES[k], DAY_COUNTS[(k + d) % DAY_COUNTS.length],
                        d % 2 == 0 ? "SIMPLE" : "COMPOUNDED", "YIELD",
                        d == 0 ? -0.004 : 0.03 + 0.02 * d));
            }
        }
        return out;
    }

    private static List<Instrument> forcedLeapDay() {
        List<Instrument> out = new ArrayList<>();
        LocalDate[] issues = {LocalDate.of(2024, 2, 29), LocalDate.of(2020, 2, 29), LocalDate.of(2024, 8, 31)};
        LocalDate[] maturities = {LocalDate.of(2028, 2, 29), LocalDate.of(2032, 2, 29), LocalDate.of(2029, 8, 31)};
        for (int i = 0; i < issues.length; i++) {
            for (int eom = 0; eom < 2; eom++) {
                for (int k = 1; k < 3; k++) {
                    out.add(withEndOfMonth(
                            plain("LEAP" + i + "_" + eom + "_" + k, issues[i], maturities[i],
                                    0.0375, FREQUENCIES[k], "ACT/ACT",
                                    k == 1 ? "SIMPLE" : "COMPOUNDED", "YIELD", 0.041),
                            eom == 1));
                }
            }
        }
        return out;
    }

    private static Instrument sample(Random rnd, String id) {
        boolean zeroCoupon = rnd.nextInt(20) == 0;
        String frequency = zeroCoupon ? "ZERO" : FREQUENCIES[rnd.nextInt(FREQUENCIES.length)];
        String dayCount = DAY_COUNTS[rnd.nextInt(DAY_COUNTS.length)];
        String convention = CONVENTIONS[rnd.nextInt(CONVENTIONS.length)];
        boolean endOfMonth = rnd.nextInt(3) == 0;
        int dom = DAYS_OF_MONTH[rnd.nextInt(DAYS_OF_MONTH.length)];

        int monthsBack = 1 + rnd.nextInt(300);
        int tenorMonths = monthsBack + 1 + rnd.nextInt(600);
        LocalDate issue = onDay(VALUATION_DATE.minusMonths(monthsBack), dom);
        LocalDate maturity = onDay(issue.plusMonths(tenorMonths), dom);
        if (!maturity.isAfter(VALUATION_DATE)) {
            maturity = onDay(VALUATION_DATE.plusMonths(12), dom);
        }

        double coupon = zeroCoupon ? 0.0 : roundTo(0.00001 + rnd.nextDouble() * 0.25, 6);
        double face = switch (rnd.nextInt(4)) {
            case 0 -> 100.0;
            case 1 -> 1000.0;
            case 2 -> 100000.0;
            default -> 10000000.0;
        };

        LocalDate firstCoupon = !zeroCoupon && rnd.nextInt(4) == 0
                ? firstCouponFor(issue, maturity, frequency, rnd) : null;
        LocalDate penultimate = !zeroCoupon && rnd.nextInt(5) == 0
                ? penultimateFor(issue, maturity, frequency, rnd) : null;
        if (firstCoupon != null && penultimate != null && firstCoupon.isAfter(penultimate)) {
            penultimate = null;
        }

        List<LocalDate> boundaries = new ArrayList<>();
        List<Double> stepRates = new ArrayList<>();
        if (!zeroCoupon && rnd.nextInt(5) == 0) {
            buildSteps(issue, maturity, dom, coupon, 2 + rnd.nextInt(3), boundaries, stepRates);
        }

        List<LocalDate> amortDates = new ArrayList<>();
        List<Double> amortFractions = new ArrayList<>();
        boolean amortizable = !zeroCoupon && dom <= 28 && !endOfMonth
                && firstCoupon == null && penultimate == null;
        if (amortizable && rnd.nextInt(5) == 0) {
            buildAmortization(issue, maturity, periodMonths(frequency), 2 + rnd.nextInt(4),
                    amortDates, amortFractions);
        }

        String stub = zeroCoupon || rnd.nextInt(3) != 0 ? "COMPOUNDED" : "SIMPLE";
        boolean quotePrice = tenorMonths >= 24 && rnd.nextInt(4) == 0;

        return new Instrument(id, issue, maturity, coupon, frequency, dayCount, face,
                firstCoupon, penultimate, convention, endOfMonth, stub,
                List.copyOf(boundaries), List.copyOf(stepRates),
                List.copyOf(amortDates), List.copyOf(amortFractions),
                quotePrice ? "CLEAN_PRICE" : "YIELD",
                quotePrice ? roundTo(80.0 + rnd.nextDouble() * 40.0, 6)
                        : roundTo(-0.01 + rnd.nextDouble() * 0.21, 6));
    }

    private static void buildSteps(LocalDate issue, LocalDate maturity, int dom, double coupon,
                                   int steps, List<LocalDate> boundaries, List<Double> rates) {
        long totalMonths = ChronoUnit.MONTHS.between(YearMonth.from(issue), YearMonth.from(maturity));
        boundaries.add(issue);
        for (int j = 1; j < steps; j++) {
            LocalDate b = onDay(issue.plusMonths(Math.round((double) totalMonths * j / steps)), dom);
            if (b.isAfter(boundaries.get(boundaries.size() - 1)) && b.isBefore(maturity)) {
                boundaries.add(b);
            }
        }
        boundaries.add(maturity);
        if (boundaries.size() < 3) {
            boundaries.clear();
            return;
        }
        for (int j = 0; j < boundaries.size() - 1; j++) {
            rates.add(roundTo(coupon * (1.0 + 0.25 * j), 6));
        }
    }

    private static void buildAmortization(LocalDate issue, LocalDate maturity, int periodMonths,
                                          int tranches, List<LocalDate> dates, List<Double> fractions) {
        long totalMonths = ChronoUnit.MONTHS.between(YearMonth.from(issue), YearMonth.from(maturity));
        long totalPeriods = totalMonths / periodMonths;
        if (totalPeriods < tranches) {
            return;
        }
        long gap = Math.max(1L, totalPeriods / tranches);
        for (int j = tranches - 1; j >= 1; j--) {
            LocalDate d = maturity.minusMonths((long) periodMonths * gap * j);
            if (d.isAfter(issue) && d.isBefore(maturity)
                    && (dates.isEmpty() || d.isAfter(dates.get(dates.size() - 1)))) {
                dates.add(d);
            }
        }
        dates.add(maturity);
        double each = roundTo(1.0 / dates.size(), 6);
        double running = 0.0;
        for (int j = 0; j < dates.size() - 1; j++) {
            fractions.add(each);
            running += each;
        }
        fractions.add(roundTo(1.0 - running, 6));
        if (fractions.get(fractions.size() - 1) <= 0.0 || dates.size() < 2) {
            dates.clear();
            fractions.clear();
        }
    }

    private static Instrument plain(String id, LocalDate issue, LocalDate maturity, double coupon,
                                    String frequency, String dayCount, String stub,
                                    String quoteType, double quoteValue) {
        return new Instrument(id, issue, maturity, roundTo(coupon, 6), frequency, dayCount, 1000.0,
                null, null, "NONE", false, frequency.equals("ZERO") ? "COMPOUNDED" : stub,
                List.of(), List.of(), List.of(), List.of(), quoteType, roundTo(quoteValue, 6));
    }

    private static Instrument withEndOfMonth(Instrument i, boolean endOfMonth) {
        return new Instrument(i.id(), i.issueDate(), i.maturityDate(), i.couponRate(), i.frequency(),
                i.dayCount(), i.faceValue(), i.firstCouponDate(), i.penultimateCouponDate(),
                i.businessDayConvention(), endOfMonth, i.stubDiscounting(), i.stepBoundaries(),
                i.stepRates(), i.amortDates(), i.amortFractions(), i.quoteType(), i.quoteValue());
    }

    private static LocalDate firstCouponFor(LocalDate issue, LocalDate maturity, String frequency, Random rnd) {
        LocalDate candidate = issue.plusMonths(periodMonths(frequency)).plusDays(1 + rnd.nextInt(20));
        return candidate.isBefore(maturity) ? candidate : null;
    }

    private static LocalDate penultimateFor(LocalDate issue, LocalDate maturity, String frequency, Random rnd) {
        LocalDate candidate = maturity.minusMonths(periodMonths(frequency)).minusDays(1 + rnd.nextInt(20));
        return candidate.isAfter(issue) && candidate.isBefore(maturity) ? candidate : null;
    }

    private static int periodMonths(String frequency) {
        return switch (frequency) {
            case "ANNUAL" -> 12;
            case "SEMI_ANNUAL" -> 6;
            case "QUARTERLY" -> 3;
            default -> 1;
        };
    }

    private static LocalDate onDay(LocalDate date, int dayOfMonth) {
        YearMonth ym = YearMonth.from(date);
        return ym.atDay(Math.min(dayOfMonth, ym.lengthOfMonth()));
    }

    private static double roundTo(double value, int decimals) {
        double scale = Math.pow(10.0, decimals);
        return Math.round(value * scale) / scale;
    }

    public static Rendered render(List<Instrument> instruments) {
        StringBuilder sheets = new StringBuilder(
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,"
                        + "first_coupon_date,penultimate_coupon_date,business_day_convention,"
                        + "end_of_month,stub_discounting\n");
        StringBuilder quotes = new StringBuilder("bond_id,quote_type,quote_value\n");
        StringBuilder steps = new StringBuilder("bond_id,start_date,end_date,rate\n");
        StringBuilder amort = new StringBuilder("bond_id,date,principal_fraction\n");

        for (Instrument i : instruments) {
            sheets.append(String.format(Locale.ROOT, "%s,%s,%s,%.6f,%s,%s,%.2f,%s,%s,%s,%s,%s%n",
                    i.id(), i.issueDate(), i.maturityDate(), i.couponRate(), i.frequency(), i.dayCount(),
                    i.faceValue(), text(i.firstCouponDate()), text(i.penultimateCouponDate()),
                    i.businessDayConvention(), i.endOfMonth(), i.stubDiscounting()).replace(
                    System.lineSeparator(), "\n"));
            quotes.append(String.format(Locale.ROOT, "%s,%s,%.6f%n", i.id(), i.quoteType(), i.quoteValue())
                    .replace(System.lineSeparator(), "\n"));
            for (int j = 0; j < i.stepRates().size(); j++) {
                steps.append(String.format(Locale.ROOT, "%s,%s,%s,%.6f%n", i.id(),
                                i.stepBoundaries().get(j), i.stepBoundaries().get(j + 1), i.stepRates().get(j))
                        .replace(System.lineSeparator(), "\n"));
            }
            for (int j = 0; j < i.amortDates().size(); j++) {
                amort.append(String.format(Locale.ROOT, "%s,%s,%.6f%n", i.id(),
                                i.amortDates().get(j), i.amortFractions().get(j))
                        .replace(System.lineSeparator(), "\n"));
            }
        }
        return new Rendered(sheets.toString(), quotes.toString(), steps.toString(), amort.toString());
    }

    private static String text(LocalDate date) {
        return date == null ? "" : date.toString();
    }
}
