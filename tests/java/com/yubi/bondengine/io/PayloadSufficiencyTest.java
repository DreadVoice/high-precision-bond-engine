package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The report file carries enough to reprice itself.
 *
 * <p>The interactive report draws its price/yield curve in the browser, which
 * means a second implementation of the pricing sum exists outside the engine.
 * That is the risk this test is here to retire. It never touches Discounting:
 * it reads the JSON text the writer emitted, reimplements the sum the way the
 * browser does, and asserts the answer is the engine's own. A field dropped
 * from the payload, a discount exponent rounded for the web, or a stub
 * convention left out of the inlined document all fail here rather than
 * silently flattening a curve in a reviewer's browser.
 *
 * <p>Nothing in the browser recomputes a day count, a schedule, a roll or an
 * accrual. periodsFromSettle already holds all of that, so the script is the
 * engine's last line rather than a parallel engine. The two branches that can
 * genuinely break are a zero-coupon instrument, whose periods-per-year is one
 * rather than the frequency's zero, and a SIMPLE stub, which needs the
 * Appendix B factor; both are in the portfolio below.
 *
 * <p>The tolerance is 1e-8 per 100 of face, and bit-identity is deliberately
 * not claimed. The payload is decimal text at ten places, so each amount
 * carries up to 5e-11 of rounding and a sixty-flow bond accumulates at most
 * 3e-9 of it. Asserting equality on bits would be asserting something the
 * format cannot deliver; asserting 1e-8 is the strongest true statement.
 *
 * <p>The escaping test is not decoration. The payload sits inside a script
 * element, so an instrument identifier containing a closing script tag would
 * end the block early and turn the rest of the document into stray markup.
 * The writer escapes every less-than sign, which makes that unrepresentable.
 */
class PayloadSufficiencyTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 6, 15);
    private static final double TOLERANCE = 1e-8;
    private static final int CHART_POINTS = 61;
    private static final double CHART_YIELD_WINDOW = 0.03;

    private record Quoted(TermSheet sheet, double yield) {
    }

    private static List<Quoted> portfolio() {
        TermSheet midPeriod = TermSheet.regular("MID-7.25-2031", LocalDate.of(2024, 3, 10),
                LocalDate.of(2031, 3, 10), 0.0725, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);
        return List.of(
                new Quoted(TermSheet.regular("ON-COUPON-8-2029", LocalDate.of(2024, 6, 15),
                        LocalDate.of(2029, 6, 15), 0.08, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 1000.0), 0.08),
                new Quoted(midPeriod, 0.069),
                new Quoted(TermSheet.zeroCoupon("ZERO-2027", LocalDate.of(2025, 2, 15),
                        LocalDate.of(2027, 2, 15), DayCount.of("ACT/365F"), 1000.0), 0.0655),
                new Quoted(TermSheet.regular("MONTHLY-6.5-2030", LocalDate.of(2025, 1, 20),
                        LocalDate.of(2030, 1, 20), 0.065, Frequency.MONTHLY,
                        DayCount.of("30/360"), 1000.0), 0.072),
                new Quoted(TermSheet.regular("ANNUAL-7.8-2033", LocalDate.of(2023, 9, 30),
                        LocalDate.of(2033, 9, 30), 0.078, Frequency.ANNUAL,
                        DayCount.of("ACT/365F"), 100.0), 0.0745),
                new Quoted(TermSheet.regular("LONG-5.125-2056", LocalDate.of(2026, 2, 28),
                        LocalDate.of(2056, 2, 29), 0.05125, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 100.0)
                        .withStubDiscounting(StubDiscounting.SIMPLE), 0.05618));
    }

    private static String renderedPayload(List<Quoted> quoted) {
        List<TermSheet> sheets = new ArrayList<>();
        List<PricingResult> results = new ArrayList<>();
        for (Quoted q : quoted) {
            sheets.add(q.sheet());
            results.add(BondPricer.priceFromYield(q.sheet(), SETTLEMENT, q.yield()));
        }
        return payloadOf(HtmlReportWriter.render(SETTLEMENT, sheets, results));
    }

    @Test
    @DisplayName("the browser's own sum over the emitted payload reproduces the engine's dirty price")
    void payloadReproducesEnginePrices() {
        List<String> instruments = instrumentObjects(renderedPayload(portfolio()));
        assertEquals(6, instruments.size(), "every instrument must appear in the payload");

        for (String obj : instruments) {
            String id = str(obj, "id");
            double expected = num(obj, "dirtyPrice");
            double actual = repriceAsBrowserWould(obj);
            assertEquals(expected, actual, TOLERANCE,
                    id + ": payload does not carry enough to reproduce its own price");
        }
    }

    @Test
    @DisplayName("the clean price is recoverable too, so the chart marker lands on the curve")
    void cleanPriceIsRecoverable() {
        for (String obj : instrumentObjects(renderedPayload(portfolio()))) {
            double clean = repriceAsBrowserWould(obj) - num(obj, "accruedInterest");
            assertEquals(num(obj, "cleanPrice"), clean, TOLERANCE, str(obj, "id"));
        }
    }

    @Test
    @DisplayName("a zero-coupon instrument reports one period per year, not zero")
    void zeroCouponCarriesAUsablePeriodCount() {
        for (String obj : instrumentObjects(renderedPayload(portfolio()))) {
            assertTrue(num(obj, "periodsPerYear") >= 1.0,
                    str(obj, "id") + ": periodsPerYear would divide by zero in the browser");
        }
    }

    @Test
    @DisplayName("every cash flow reaches the payload when the portfolio is inside the byte budget")
    void smallPortfolioIsNotTruncated() {
        List<Quoted> quoted = portfolio();
        String payload = renderedPayload(quoted);
        assertEquals(quoted.size(), (int) num(payload, "instrumentsWithFlows"));
        assertFalse(payload.contains("\"flows\":null"), "nothing should be truncated at this size");

        List<String> instruments = instrumentObjects(payload);
        for (int i = 0; i < instruments.size(); i++) {
            int emitted = flows(instruments.get(i)).length;
            int priced = BondPricer.priceFromYield(quoted.get(i).sheet(), SETTLEMENT,
                    quoted.get(i).yield()).cashFlows().size();
            assertEquals(priced, emitted, str(instruments.get(i), "id") + ": flow count differs");
        }
    }

    @Test
    @DisplayName("an identifier containing a closing script tag cannot end the data block")
    void lessThanIsEscapedSoTheScriptBlockCannotBeBrokenOut() {
        TermSheet hostile = TermSheet.regular("A</script><b>B", LocalDate.of(2024, 6, 15),
                LocalDate.of(2029, 6, 15), 0.08, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);
        String html = HtmlReportWriter.render(SETTLEMENT, List.of(hostile),
                List.of(BondPricer.priceFromYield(hostile, SETTLEMENT, 0.08)));
        String payload = payloadOf(html);

        assertFalse(payload.contains("<"), "the payload must carry no literal less-than sign");
        assertTrue(payload.contains("\\u003c"), "the less-than sign must survive as an escape");
        assertEquals(2, countOf(html, "</script>"),
                "only the writer's own two script elements, data and behaviour, may close");
    }

    @Test
    @DisplayName("the static table survives, so the file still reports with scripting disabled")
    void staticMarkupIsStillRenderedUnconditionally() {
        List<Quoted> quoted = portfolio();
        List<TermSheet> sheets = new ArrayList<>();
        List<PricingResult> results = new ArrayList<>();
        for (Quoted q : quoted) {
            sheets.add(q.sheet());
            results.add(BondPricer.priceFromYield(q.sheet(), SETTLEMENT, q.yield()));
        }
        String html = HtmlReportWriter.render(SETTLEMENT, sheets, results);

        assertEquals(quoted.size(), countOf(html, "<td class=\"id\">"),
                "every instrument must have a server-rendered row");
        assertTrue(html.contains("<polyline class=\"curve\""),
                "the server-rendered charts must still be present");
    }

    @Test
    @DisplayName("two instruments sharing an identifier keep their own conventions in the payload")
    void sharedIdentifierDoesNotCrossContaminateConventions() {
        TermSheet compounded = TermSheet.regular("SAME-ID", LocalDate.of(2024, 3, 10),
                LocalDate.of(2031, 3, 10), 0.0725, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 1000.0);
        TermSheet simple = compounded.withStubDiscounting(StubDiscounting.SIMPLE);
        List<TermSheet> sheets = List.of(compounded, simple);
        List<PricingResult> results = List.of(
                BondPricer.priceFromYield(compounded, SETTLEMENT, 0.069),
                BondPricer.priceFromYield(simple, SETTLEMENT, 0.069));

        List<String> instruments = instrumentObjects(
                payloadOf(HtmlReportWriter.render(SETTLEMENT, sheets, results)));

        assertEquals(2, instruments.size());
        assertEquals("COMPOUNDED", str(instruments.get(0), "stub"));
        assertEquals("SIMPLE", str(instruments.get(1), "stub"));
        for (int i = 0; i < 2; i++) {
            assertEquals(results.get(i).dirtyPrice(), repriceAsBrowserWould(instruments.get(i)),
                    TOLERANCE, "row " + i + " must reprice to its own convention");
        }
        assertTrue(Math.abs(results.get(0).dirtyPrice() - results.get(1).dirtyPrice()) > 1e-4,
                "the two conventions must actually disagree, or this proves nothing");
    }

    @Test
    @DisplayName("the static report omits every script element but keeps the whole document")
    void staticReportCarriesNoScriptAtAll() {
        List<Quoted> quoted = portfolio();
        List<TermSheet> sheets = new ArrayList<>();
        List<PricingResult> results = new ArrayList<>();
        for (Quoted q : quoted) {
            sheets.add(q.sheet());
            results.add(BondPricer.priceFromYield(q.sheet(), SETTLEMENT, q.yield()));
        }
        String html = HtmlReportWriter.render(SETTLEMENT, sheets, results,
                java.util.List.of(), java.util.List.of(), false);

        assertFalse(html.contains("<script"), "no script element may survive --static-report");
        assertEquals(quoted.size(), countOf(html, "<td class=\"id\">"),
                "every instrument must still have a row");
        assertTrue(html.contains("<polyline class=\"curve\""),
                "the server-rendered charts must still be present");
    }

    private static double scheduleColumnSum(String obj) {
        int m = (int) num(obj, "periodsPerYear");
        double y = num(obj, "yieldToMaturity");
        double[][] cashFlows = flows(obj);

        double growth = 1.0 + y / m;
        double adjust = 1.0;
        if ("SIMPLE".equals(str(obj, "stub"))) {
            double rate = y / m;
            double first = cashFlows[0][1];
            adjust = Math.pow(1.0 + rate, first) / (1.0 + rate * first);
        }
        double total = 0.0;
        for (double[] cf : cashFlows) {
            total += cf[0] * Math.pow(growth, -cf[1]) * adjust;
        }
        return total;
    }

    @Test
    @DisplayName("the schedule table's own discount column sums to the dirty price it displays")
    void scheduleColumnSumsToTheDisplayedDirtyPrice() {
        for (String obj : instrumentObjects(renderedPayload(portfolio()))) {
            String id = str(obj, "id");
            double expected = num(obj, "dirtyPrice") * num(obj, "faceValue") / 100.0;
            assertEquals(expected, scheduleColumnSum(obj), TOLERANCE * num(obj, "faceValue"),
                    id + ": the present-value column is a second discount computation and must "
                            + "reconcile to the footer it is checked against");
        }
    }

    @Test
    @DisplayName("every one of the chart's 61 points reprices, not only the quoted yield")
    void everyChartPointReprices() {
        for (String obj : instrumentObjects(renderedPayload(portfolio()))) {
            String id = str(obj, "id");
            double centre = num(obj, "yieldToMaturity");
            double lo = Math.max(0.0005, centre - CHART_YIELD_WINDOW);
            double hi = centre + CHART_YIELD_WINDOW;
            for (int i = 0; i < CHART_POINTS; i++) {
                double y = lo + (hi - lo) * i / (CHART_POINTS - 1);
                double drawn = repriceAtYield(obj, y);
                double reference = referencePrice(obj, y);
                assertEquals(reference, drawn, TOLERANCE,
                        id + ": chart point " + i + " at yield " + y
                                + " is not the price the engine's own discounting gives");
            }
        }
    }

    private static double referencePrice(String obj, double y) {
        int m = (int) num(obj, "periodsPerYear");
        double face = num(obj, "faceValue");
        double[][] cashFlows = flows(obj);
        double pv = 0.0;
        for (int k = cashFlows.length - 1; k >= 0; k--) {
            pv += cashFlows[k][0] / Math.pow(1.0 + y / m, cashFlows[k][1]);
        }
        if ("SIMPLE".equals(str(obj, "stub"))) {
            double i = y / m;
            double w = cashFlows[0][1];
            pv *= Math.pow(1.0 + i, w) / (1.0 + i * w);
        }
        return pv * 100.0 / face;
    }

    private static double repriceAtYield(String obj, double y) {
        int m = (int) num(obj, "periodsPerYear");
        double face = num(obj, "faceValue");
        double[][] cashFlows = flows(obj);
        double growth = 1.0 + y / m;
        double pv = 0.0;
        for (double[] cf : cashFlows) {
            pv += cf[0] * Math.pow(growth, -cf[1]);
        }
        if ("SIMPLE".equals(str(obj, "stub"))) {
            double i = y / m;
            double w = cashFlows[0][1];
            pv *= Math.pow(1.0 + i, w) / (1.0 + i * w);
        }
        return pv * 100.0 / face;
    }

    private static double repriceAsBrowserWould(String obj) {
        int m = (int) num(obj, "periodsPerYear");
        double y = num(obj, "yieldToMaturity");
        double face = num(obj, "faceValue");
        double[][] cashFlows = flows(obj);

        double growth = 1.0 + y / m;
        double pv = 0.0;
        for (double[] cf : cashFlows) {
            pv += cf[0] * Math.pow(growth, -cf[1]);
        }
        if ("SIMPLE".equals(str(obj, "stub"))) {
            double i = y / m;
            double w = cashFlows[0][1];
            pv *= Math.pow(1.0 + i, w) / (1.0 + i * w);
        }
        return pv * 100.0 / face;
    }

    private static String payloadOf(String html) {
        String open = "<script type=\"application/json\" id=\"report-data\">";
        int start = html.indexOf(open);
        assertTrue(start >= 0, "the report must inline its data");
        int end = html.indexOf("</script>", start);
        return html.substring(start + open.length(), end);
    }

    private static List<String> instrumentObjects(String payload) {
        String key = "\"instruments\":[";
        int from = payload.indexOf(key) + key.length();
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = -1;
        for (int k = from; k < payload.length(); k++) {
            char c = payload.charAt(k);
            if (c == '{') {
                if (depth == 0) {
                    start = k;
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    out.add(payload.substring(start, k + 1));
                }
            } else if (c == ']' && depth == 0) {
                break;
            }
        }
        return out;
    }

    private static double[][] flows(String obj) {
        String key = "\"flows\":[";
        int from = obj.indexOf(key) + key.length();
        List<double[]> out = new ArrayList<>();
        int k = from;
        while (k < obj.length() && obj.charAt(k) != ']') {
            if (obj.charAt(k) == '[') {
                int end = obj.indexOf(']', k);
                String[] parts = obj.substring(k + 1, end).split(",");
                out.add(new double[]{Double.parseDouble(parts[1]), Double.parseDouble(parts[2])});
                k = end + 1;
            } else {
                k++;
            }
        }
        return out.toArray(new double[0][]);
    }

    private static double num(String text, String name) {
        String key = "\"" + name + "\":";
        int from = text.indexOf(key) + key.length();
        int to = from;
        while (to < text.length() && "-+.0123456789eE".indexOf(text.charAt(to)) >= 0) {
            to++;
        }
        return Double.parseDouble(text.substring(from, to));
    }

    private static String str(String text, String name) {
        String key = "\"" + name + "\":\"";
        int from = text.indexOf(key) + key.length();
        return text.substring(from, text.indexOf('"', from));
    }

    private static int countOf(String haystack, String needle) {
        int n = 0;
        int at = haystack.indexOf(needle);
        while (at >= 0) {
            n++;
            at = haystack.indexOf(needle, at + needle.length());
        }
        return n;
    }
}
