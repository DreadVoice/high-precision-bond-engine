package com.yubi.bondengine.stress;

import com.yubi.bondengine.batch.BatchPricer;
import com.yubi.bondengine.batch.BondBatch;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.io.AmortizationCsvLoader;
import com.yubi.bondengine.io.CouponScheduleCsvLoader;
import com.yubi.bondengine.io.MarketDataCsvLoader;
import com.yubi.bondengine.io.MarketQuote;
import com.yubi.bondengine.io.TermSheetCsvLoader;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The invariant suite run over the out-of-sample stress portfolio.
 *
 * <p>The point of this file is that nothing in it knows what the right
 * answer is. Every assertion is a property the price function must satisfy
 * whatever the instrument: the price identity, monotonicity in yield,
 * agreement between the analytic sensitivities and finite differences,
 * agreement between the vectorised path and the per-bond reference, and the
 * price/yield round trip. Properties are what let a thousand awkward
 * instruments be checked without a thousand expected values, and the
 * instruments here are deliberately the awkward ones: see
 * {@link StressPortfolioGenerator}.
 *
 * <p>The data is loaded from the committed CSVs through the production
 * loaders rather than constructed in memory, so the ingestion path is under
 * test too, and the first assertion is that those files are byte-for-byte
 * what the generator produces. Without that check the committed data could
 * drift into something no longer representing the space it claims to cover.
 */
class StressPortfolioTest {

    private static final Path DIR = Path.of("tests", "resources", "stress");
    private static final LocalDate SETTLEMENT = StressPortfolioGenerator.VALUATION_DATE;

    private static List<TermSheet> portfolio;
    private static Map<String, MarketQuote> quotes;
    private static List<Double> yields;

    @BeforeAll
    static void load() {
        List<TermSheet> sheets = TermSheetCsvLoader.load(DIR.resolve("termsheets.csv"));
        sheets = CouponScheduleCsvLoader.attach(sheets, DIR.resolve("coupon-schedule.csv"));
        sheets = AmortizationCsvLoader.attach(sheets, DIR.resolve("amortization.csv"));
        portfolio = sheets;
        quotes = MarketDataCsvLoader.load(DIR.resolve("marketdata.csv"));

        List<Double> resolved = new ArrayList<>(portfolio.size());
        for (TermSheet ts : portfolio) {
            MarketQuote quote = quotes.get(ts.id());
            resolved.add(switch (quote.type()) {
                case YIELD -> quote.value();
                case CLEAN_PRICE -> BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, quote.value());
            });
        }
        yields = List.copyOf(resolved);
    }

    @Test
    @DisplayName("the committed stress data is exactly what the generator produces")
    void committedDataMatchesGenerator() throws IOException {
        StressPortfolioGenerator.Rendered expected =
                StressPortfolioGenerator.render(StressPortfolioGenerator.generate());

        assertEquals(expected.termSheets(), read("termsheets.csv"));
        assertEquals(expected.marketData(), read("marketdata.csv"));
        assertEquals(expected.couponSchedule(), read("coupon-schedule.csv"));
        assertEquals(expected.amortization(), read("amortization.csv"));
    }

    @Test
    @DisplayName("the portfolio covers the conventions the earlier random tests never reached")
    void coverageIsActuallyBroad() {
        assertTrue(portfolio.size() > 1200, "expected a portfolio of over 1200 instruments");

        assertTrue(portfolio.stream().anyMatch(ts -> ts.endOfMonth()), "no end-of-month instrument");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.issueDate().getDayOfMonth() >= 29)
                        || portfolio.stream().anyMatch(ts -> ts.maturityDate().getDayOfMonth() >= 29),
                "no instrument rolls on day 29 to 31");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.firstCouponDate() != null), "no front stub");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.penultimateCouponDate() != null), "no back stub");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.couponSchedule().isStepUp()), "no step-up");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.amortization().isAmortizing()), "no amortizer");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.stubDiscounting().isSimple()),
                "no instrument uses the Treasury stub convention");
        assertTrue(portfolio.stream().anyMatch(ts -> ts.frequency().isZeroCoupon()), "no zero-coupon");
        assertEquals(4, portfolio.stream().map(TermSheet::businessDayConvention).distinct().count(),
                "all four business day conventions should appear");
        assertEquals(6, portfolio.stream().map(TermSheet::dayCount).distinct().count(),
                "all six day counts should appear");
        assertTrue(yields.stream().anyMatch(y -> y < 0.0), "no negative yield");
        assertTrue(portfolio.stream().anyMatch(ts -> !ts.maturityDate().isAfter(SETTLEMENT.plusDays(2))),
                "no instrument maturing within two days of settlement");
    }

    @Test
    @DisplayName("every instrument satisfies the price identity, monotonicity and the round trip")
    void invariantsHoldAcrossThePortfolio() {
        for (int i = 0; i < portfolio.size(); i++) {
            TermSheet ts = portfolio.get(i);
            double y = yields.get(i);
            String where = ts.id() + " at yield " + y;

            PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, y);

            assertTrue(Double.isFinite(r.dirtyPrice()) && r.dirtyPrice() > 0.0,
                    where + ": dirty price must be positive and finite, got " + r.dirtyPrice());
            assertEquals(r.dirtyPrice(), r.cleanPrice() + r.accruedInterest(),
                    Math.abs(r.dirtyPrice()) * 1e-12, where + ": dirty must equal clean plus accrued");

            double up = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, y + 1e-4);
            assertTrue(up < r.dirtyPrice(),
                    where + ": price must strictly decrease in yield, got " + up + " at a higher yield");

            double roundTrip = BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, r.dirtyPrice());
            assertEquals(y, roundTrip, 1e-9, where + ": the price/yield round trip must close");

            assertTrue(Double.isFinite(r.modifiedDuration()) && r.modifiedDuration() > 0.0,
                    where + ": modified duration must be positive, got " + r.modifiedDuration());
            assertTrue(Double.isFinite(r.convexity()) && r.convexity() > 0.0,
                    where + ": convexity must be positive, got " + r.convexity());
            assertTrue(r.weightedAverageLife() > 0.0,
                    where + ": weighted average life must be positive");
        }
    }

    @Test
    @DisplayName("analytic modified duration matches a finite difference on every instrument")
    void analyticDurationMatchesFiniteDifferenceEverywhere() {
        for (int i = 0; i < portfolio.size(); i++) {
            TermSheet ts = portfolio.get(i);
            double y = yields.get(i);
            PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, y);

            double h = 1e-7;
            double up = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, y + h);
            double down = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, y - h);
            double expected = -((up - down) / (2.0 * h)) / r.dirtyPrice();

            assertEquals(expected, r.modifiedDuration(), Math.abs(expected) * 1e-4 + 1e-9,
                    ts.id() + " at yield " + y + ": analytic duration disagrees with the numerical one");
        }
    }

    @Test
    @DisplayName("the vectorised batch path agrees with the per-bond reference across the portfolio")
    void vectorisedAgreesWithReference() {
        double[] yieldVector = new double[portfolio.size()];
        for (int i = 0; i < yieldVector.length; i++) {
            yieldVector[i] = yields.get(i);
        }

        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);
        double[] fast = BatchPricer.priceVectorised(batch, yieldVector);
        double[] reference = BatchPricer.priceReference(portfolio, SETTLEMENT, yieldVector);

        for (int i = 0; i < fast.length; i++) {
            assertEquals(reference[i], fast[i], Math.abs(reference[i]) * 1e-12,
                    portfolio.get(i).id() + ": the fast path must agree with the reference path");
        }
    }

    @Test
    @DisplayName("the parallel batch path is bit-for-bit identical to the serial one")
    void parallelIsBitIdenticalToSerial() {
        double[] yieldVector = new double[portfolio.size()];
        for (int i = 0; i < yieldVector.length; i++) {
            yieldVector[i] = yields.get(i);
        }

        BondBatch batch = BondBatch.of(portfolio, SETTLEMENT);
        double[] serial = BatchPricer.priceVectorised(batch, yieldVector);

        for (int repeat = 0; repeat < 8; repeat++) {
            double[] parallel = BatchPricer.priceParallel(batch, yieldVector);
            for (int i = 0; i < serial.length; i++) {
                assertEquals(Double.doubleToLongBits(serial[i]), Double.doubleToLongBits(parallel[i]),
                        portfolio.get(i).id() + ": parallel pricing must be bit-identical to serial, "
                                + "not merely close; got " + parallel[i] + " against " + serial[i]);
            }
        }
    }

    @Test
    @DisplayName("parallel valuation of the whole portfolio reproduces the serial results exactly")
    void parallelValuationReproducesSerialResults() {
        List<PricingResult> serial = new ArrayList<>(portfolio.size());
        for (int i = 0; i < portfolio.size(); i++) {
            serial.add(BondPricer.priceFromYield(portfolio.get(i), SETTLEMENT, yields.get(i)));
        }

        PricingResult[] parallel = new PricingResult[portfolio.size()];
        java.util.stream.IntStream.range(0, portfolio.size()).parallel().forEach(i ->
                parallel[i] = BondPricer.priceFromYield(portfolio.get(i), SETTLEMENT, yields.get(i)));

        for (int i = 0; i < serial.size(); i++) {
            assertEquals(serial.get(i), parallel[i],
                    portfolio.get(i).id() + ": pricing across threads must give the identical record");
        }
    }

    @Test
    @DisplayName("cash flows are ordered, positive and end at redemption on every instrument")
    void cashFlowsAreWellFormed() {
        for (int i = 0; i < portfolio.size(); i++) {
            TermSheet ts = portfolio.get(i);
            PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, yields.get(i));
            List<CashFlow> flows = r.cashFlows();

            assertFalse(flows.isEmpty(), ts.id() + ": a live instrument must have at least one cash flow");

            double previousPeriods = 0.0;
            LocalDate previousDate = SETTLEMENT;
            double principal = 0.0;
            for (CashFlow cf : flows) {
                assertTrue(cf.periodsFromSettle() >= 0.0,
                        ts.id() + ": a discount exponent may be zero on a period that accrues "
                                + "nothing, but it may never be negative");
                if (cf.periodsFromSettle() == previousPeriods) {
                    assertEquals(0.0, cf.couponAmount(),
                            ts.id() + ": two flows share a discount exponent, so the period "
                                    + "between them measured zero under its own convention. That "
                                    + "is legal for the 30/360 family, but it must then pay no "
                                    + "interest; a repeated exponent on a paying period would be "
                                    + "a schedule error");
                } else {
                    assertTrue(cf.periodsFromSettle() > previousPeriods,
                            ts.id() + ": flow periods must never decrease");
                }
                assertTrue(cf.paymentDate().isAfter(previousDate)
                                || cf.paymentDate().equals(previousDate),
                        ts.id() + ": payment dates must not go backwards");
                assertTrue(Double.isFinite(cf.totalAmount()),
                        ts.id() + ": every flow amount must be finite");
                previousPeriods = cf.periodsFromSettle();
                previousDate = cf.paymentDate();
                principal += cf.principalAmount();
            }

            double expectedPrincipal = ts.faceValue() * ts.amortization().outstandingFractionAt(SETTLEMENT);
            assertEquals(expectedPrincipal, principal, Math.abs(expectedPrincipal) * 1e-9,
                    ts.id() + ": the remaining flows must repay exactly the outstanding principal");
        }
    }

    private static String read(String name) throws IOException {
        return Files.readString(DIR.resolve(name));
    }
}
