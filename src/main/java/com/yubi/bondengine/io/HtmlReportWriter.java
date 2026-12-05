package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.CurveValuation;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandCurve;
import com.yubi.bondengine.elasticity.ElasticityCalculator;
import com.yubi.bondengine.pricing.BondPricer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Renders a self-contained HTML valuation report with inline SVG charts.
 *
 * <p>No JavaScript, no CDN, no templating engine, no server. The report is a
 * single file that opens from disk, which keeps the user-interface
 * requirement answered without adding a deployment surface the challenge
 * never asked for.
 *
 * <p>The price/yield chart is the useful one: it shows the downward slope
 * and the convexity of the curve, so the two headline invariants are visible
 * rather than merely asserted.
 *
 * <p>The demand section is drawn per instrument from supplied placement
 * data, and is omitted entirely when none was supplied. An earlier version
 * drew one hardcoded curve for every portfolio, which looked like analysis
 * and was decoration: the same picture appeared whatever was priced.
 *
 * <p>Charts are capped per section, because an SVG per instrument over a
 * thousand-instrument portfolio is tens of megabytes of inline markup. The
 * cap is stated in the report whenever it truncates, since a table of seven
 * instruments above six charts otherwise reads as a defect rather than a
 * decision. Tabular output is never truncated, and JSON output never is.
 */
public final class HtmlReportWriter {

    private static final int MAX_CHARTED_BONDS = 6;
    private static final int CURVE_POINTS = 61;
    private static final double YIELD_WINDOW = 0.03;

    private static final int PLOT_X = 62;
    private static final int PLOT_Y = 18;
    private static final int PLOT_W = 596;
    private static final int PLOT_H = 184;
    private static final int SVG_W = 700;
    private static final int SVG_H = 248;

    private HtmlReportWriter() {
    }

    public static void write(Path path, LocalDate valuationDate, List<TermSheet> sheets,
                             List<PricingResult> results) {
        write(path, valuationDate, sheets, results, List.of());
    }

    public static void write(Path path, LocalDate valuationDate, List<TermSheet> sheets,
                             List<PricingResult> results, List<DemandAnalysis> demand) {
        write(path, valuationDate, sheets, results, demand, List.of());
    }

    public static void write(Path path, LocalDate valuationDate, List<TermSheet> sheets,
                             List<PricingResult> results, List<DemandAnalysis> demand,
                             List<CurveValuation> curve) {
        String html = render(valuationDate, sheets, results, demand, curve);
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, html, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + path, e);
        }
    }

    static String render(LocalDate valuationDate, List<TermSheet> sheets, List<PricingResult> results) {
        return render(valuationDate, sheets, results, List.of());
    }

    static String render(LocalDate valuationDate, List<TermSheet> sheets, List<PricingResult> results,
                         List<DemandAnalysis> demand) {
        return render(valuationDate, sheets, results, demand, List.of());
    }

    static String render(LocalDate valuationDate, List<TermSheet> sheets, List<PricingResult> results,
                         List<DemandAnalysis> demand, List<CurveValuation> curve) {
        StringBuilder body = new StringBuilder(8192);

        body.append("<table><thead><tr>")
                .append("<th>Instrument</th><th>Clean</th><th>Accrued</th><th>Dirty</th>")
                .append("<th>YTM</th><th>Mac. Dur.</th><th>Mod. Dur.</th><th>DV01</th><th>Convexity</th><th>WAL (yr)</th>")
                .append("</tr></thead><tbody>");
        for (PricingResult r : results) {
            body.append("<tr>")
                    .append("<td class=\"id\">").append(esc(r.bondId())).append("</td>")
                    .append(cell(r.cleanPrice(), 6))
                    .append(cell(r.accruedInterest(), 6))
                    .append(cell(r.dirtyPrice(), 6))
                    .append(cell(r.yieldToMaturity() * 100.0, 4)).append("")
                    .append(cell(r.macaulayDuration(), 4))
                    .append(cell(r.modifiedDuration(), 4))
                    .append(cell(r.dv01(), 6))
                    .append(cell(r.convexity(), 4))
                    .append(cell(r.weightedAverageLife(), 4))
                    .append("</tr>");
        }
        body.append("</tbody></table>");
        body.append("<p class=\"note\">Prices are per 100 of face value. YTM is shown in percent; "
                + "DV01 is the price change per basis point, per 100 of face.</p>");

        int charted = Math.min(MAX_CHARTED_BONDS, results.size());
        body.append(chartCapNote(charted, results.size(), "price/yield chart"));
        for (int i = 0; i < charted; i++) {
            PricingResult r = results.get(i);
            TermSheet ts = sheets.stream()
                    .filter(s -> s.id().equals(r.bondId()))
                    .findFirst()
                    .orElse(null);
            if (ts == null) {
                continue;
            }
            body.append(priceYieldChart(ts, valuationDate, r));
        }

        if (!curve.isEmpty()) {
            body.append(curveSection(curve));
        }
        if (!demand.isEmpty()) {
            body.append(demandSection(demand));
        }

        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Bond Valuation Report</title>
                <style>
                  :root {
                    --bg: #fbfbfa; --surface: #ffffff; --text: #1a1a18; --muted: #6b6b66;
                    --border: #e4e4e0; --accent: #2b5ea8; --accent-soft: #d6e2f4; --grid: #ededea;
                  }
                  :root:not([data-theme="light"]) {
                    @media (prefers-color-scheme: dark) {
                      --bg: #16161a; --surface: #1e1e23; --text: #ececf0; --muted: #9a9aa4;
                      --border: #2e2e36; --accent: #7aa7e8; --accent-soft: #2a3b55; --grid: #292932;
                    }
                  }
                  * { box-sizing: border-box; }
                  body {
                    margin: 0; padding: 32px 16px 64px; background: var(--bg); color: var(--text);
                    font: 15px/1.55 ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif;
                  }
                  main { max-width: 760px; margin: 0 auto; }
                  h1 { font-size: 22px; letter-spacing: -0.01em; margin: 0 0 4px; }
                  h2 { font-size: 15px; font-weight: 600; margin: 32px 0 8px; }
                  .sub { color: var(--muted); font-size: 13px; margin: 0 0 28px; }
                  table { width: 100%%; border-collapse: collapse; font-variant-numeric: tabular-nums;
                          font-size: 13px; background: var(--surface);
                          border: 1px solid var(--border); border-radius: 8px; overflow: hidden; }
                  th, td { padding: 7px 9px; text-align: right; border-bottom: 1px solid var(--border); }
                  th { background: var(--accent-soft); font-weight: 600; font-size: 12px;
                       text-align: right; white-space: nowrap; }
                  th:first-child, td.id { text-align: left; }
                  tbody tr:last-child td { border-bottom: none; }
                  .note { color: var(--muted); font-size: 12px; margin: 10px 0 0; }
                  figure { margin: 14px 0 0; padding: 12px; background: var(--surface);
                           border: 1px solid var(--border); border-radius: 8px; }
                  figcaption { color: var(--muted); font-size: 12px; margin-top: 6px; }
                  svg { display: block; width: 100%%; height: auto; }
                  .axis { stroke: var(--border); stroke-width: 1; }
                  .grid { stroke: var(--grid); stroke-width: 1; }
                  .curve { fill: none; stroke: var(--accent); stroke-width: 2;
                           stroke-linejoin: round; stroke-linecap: round; }
                  .tick { fill: var(--muted); font-size: 10px; font-variant-numeric: tabular-nums; }
                  .marker { fill: var(--accent); }
                  @media (max-width: 640px) { body { padding: 20px 16px 48px; } }
                </style>
                </head>
                <body>
                <main>
                <h1>Bond Valuation Report</h1>
                <p class="sub">Valuation date %s &middot; %d instrument(s) &middot; deterministic run</p>
                %s
                </main>
                </body>
                </html>
                """.formatted(valuationDate, results.size(), body);
    }

    private static String priceYieldChart(TermSheet ts, LocalDate valuationDate, PricingResult r) {
        double centre = r.yieldToMaturity();
        double lo = Math.max(0.0005, centre - YIELD_WINDOW);
        double hi = centre + YIELD_WINDOW;

        double[] yields = new double[CURVE_POINTS];
        double[] prices = new double[CURVE_POINTS];
        double pMin = Double.MAX_VALUE;
        double pMax = -Double.MAX_VALUE;

        for (int i = 0; i < CURVE_POINTS; i++) {
            double y = lo + (hi - lo) * i / (CURVE_POINTS - 1.0);
            yields[i] = y;
            double p = BondPricer.cleanPriceFromYield(ts, valuationDate, y);
            prices[i] = p;
            pMin = Math.min(pMin, p);
            pMax = Math.max(pMax, p);
        }
        double pad = Math.max(1e-6, (pMax - pMin) * 0.08);
        double yLo = pMin - pad;
        double yHi = pMax + pad;

        StringBuilder pts = new StringBuilder(CURVE_POINTS * 14);
        for (int i = 0; i < CURVE_POINTS; i++) {
            pts.append(num(sx(yields[i], lo, hi), 2)).append(',')
                    .append(num(sy(prices[i], yLo, yHi), 2)).append(' ');
        }

        double markX = sx(centre, lo, hi);
        double markY = sy(r.cleanPrice(), yLo, yHi);

        StringBuilder grid = new StringBuilder();
        for (int g = 0; g <= 4; g++) {
            double gy = PLOT_Y + PLOT_H * g / 4.0;
            double gv = yHi - (yHi - yLo) * g / 4.0;
            grid.append("<line class=\"grid\" x1=\"").append(PLOT_X).append("\" y1=\"").append(num(gy, 1))
                    .append("\" x2=\"").append(PLOT_X + PLOT_W).append("\" y2=\"").append(num(gy, 1))
                    .append("\"/>")
                    .append("<text class=\"tick\" x=\"").append(PLOT_X - 8).append("\" y=\"")
                    .append(num(gy + 3, 1)).append("\" text-anchor=\"end\">")
                    .append(num(gv, 2)).append("</text>");
        }
        for (int g = 0; g <= 4; g++) {
            double gx = PLOT_X + PLOT_W * g / 4.0;
            double gv = (lo + (hi - lo) * g / 4.0) * 100.0;
            grid.append("<text class=\"tick\" x=\"").append(num(gx, 1)).append("\" y=\"")
                    .append(PLOT_Y + PLOT_H + 16).append("\" text-anchor=\"middle\">")
                    .append(num(gv, 2)).append("%</text>");
        }

        return """
                <h2>%s: price / yield</h2>
                <figure>
                <svg viewBox="0 0 %d %d" role="img" aria-label="Clean price against yield for %s">
                %s
                <line class="axis" x1="%d" y1="%d" x2="%d" y2="%d"/>
                <line class="axis" x1="%d" y1="%d" x2="%d" y2="%d"/>
                <polyline class="curve" points="%s"/>
                <circle class="marker" cx="%s" cy="%s" r="3.5"/>
                <text class="tick" x="%d" y="%d" text-anchor="middle">yield</text>
                </svg>
                <figcaption>Downward sloping and convex, as it must be. Marker sits at the quoted
                yield of %s%% and clean price %s.</figcaption>
                </figure>
                """.formatted(
                esc(ts.id()), SVG_W, SVG_H, esc(ts.id()),
                grid,
                PLOT_X, PLOT_Y, PLOT_X, PLOT_Y + PLOT_H,
                PLOT_X, PLOT_Y + PLOT_H, PLOT_X + PLOT_W, PLOT_Y + PLOT_H,
                pts.toString().trim(),
                num(markX, 2), num(markY, 2),
                PLOT_X + PLOT_W / 2, SVG_H - 6,
                num(centre * 100.0, 4), num(r.cleanPrice(), 6));
    }

    private static String demandSection(List<DemandAnalysis> demand) {
        StringBuilder out = new StringBuilder(2048);
        out.append("<h2>Placement demand</h2>");
        out.append("<table><thead><tr>")
                .append("<th>Instrument</th><th>Model</th><th>Offer</th><th>Elasticity</th>")
                .append("<th>Baseline volume</th><th>Revenue at offer</th><th>Revenue-max price</th>")
                .append("</tr></thead><tbody>");
        for (DemandAnalysis d : demand) {
            out.append("<tr>")
                    .append("<td class=\"id\">").append(esc(d.bondId())).append("</td>")
                    .append("<td>").append(esc(d.model().name())).append("</td>")
                    .append(cell(d.offerPrice(), 6))
                    .append(cell(d.elasticity(), 4))
                    .append(cell(d.baselineVolume(), 0))
                    .append(cell(d.revenueAtOffer(), 0))
                    .append("<td>")
                    .append(d.interiorRevenueOptimum() ? num(d.revenueMaximisingPrice(), 4)
                            : esc("none, " + d.revenueDirection()))
                    .append("</td>")
                    .append("</tr>");
        }
        out.append("</tbody></table>");
        out.append("<p class=\"note\">Elasticity is recomputed from the calibrated curve, not echoed "
                + "from the input. Under constant elasticity revenue is monotone in price, so no "
                + "revenue-maximising price exists and none is reported.</p>");

        int charted = Math.min(MAX_CHARTED_BONDS, demand.size());
        out.append(chartCapNote(charted, demand.size(), "revenue chart"));
        for (int i = 0; i < charted; i++) {
            out.append(revenueChart(demand.get(i)));
        }
        return out.toString();
    }

    private static String curveSection(List<CurveValuation> curve) {
        CurveValuation first = curve.get(0);
        StringBuilder out = new StringBuilder(1024);
        out.append("<h2>Curve-discounted valuation</h2>");
        out.append("<p class=\"note\">Every flow discounted at the zero rate for its own tenor, ")
                .append(esc(first.currency())).append(" curve as of ").append(first.curveAsOf())
                .append(", set against the single-yield price implied by each quote. A positive ")
                .append("spread means the instrument is quoted cheap to the curve.</p>");
        out.append("<table><thead><tr>")
                .append("<th>Instrument</th><th>Curve clean</th><th>Quoted clean</th><th>Basis</th>")
                .append("<th>Curve YTM</th><th>Quoted YTM</th><th>Spread (bp)</th>")
                .append("</tr></thead><tbody>");
        for (CurveValuation c : curve) {
            out.append("<tr>")
                    .append("<td class=\"id\">").append(esc(c.bondId())).append("</td>")
                    .append(cell(c.curveCleanPrice(), 6))
                    .append(cell(c.quotedCleanPrice(), 6))
                    .append(cell(c.basisPer100(), 6))
                    .append(cell(c.curveImpliedYield() * 100.0, 4))
                    .append(cell(c.quotedYield() * 100.0, 4))
                    .append(cell(c.spreadBasisPoints(), 2))
                    .append("</tr>");
        }
        out.append("</tbody></table>");
        return out.toString();
    }

    private static String chartCapNote(int charted, int total, String what) {
        if (charted >= total) {
            return "";
        }
        return "<p class=\"note\">Charts are capped at " + MAX_CHARTED_BONDS + " per section to keep "
                + "this file self-contained and small: showing the first " + charted + " of " + total
                + " instruments as a " + what + ". Every instrument above appears in the table, and "
                + "all " + total + " are in <code>valuations.json</code> in full.</p>";
    }

    private static String revenueChart(DemandAnalysis analysis) {
        DemandCurve curve = analysis.curve();
        double lo = analysis.offerPrice() * 0.6;
        double hi = analysis.offerPrice() * 1.4;
        int n = 61;

        double[] prices = new double[n];
        double[] revenues = new double[n];
        double rMin = Double.MAX_VALUE;
        double rMax = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double p = lo + (hi - lo) * i / (n - 1.0);
            prices[i] = p;
            revenues[i] = ElasticityCalculator.revenue(curve, p);
            rMin = Math.min(rMin, revenues[i]);
            rMax = Math.max(rMax, revenues[i]);
        }
        double pad = Math.max(1e-9, (rMax - rMin) * 0.08);
        double yLo = rMin - pad;
        double yHi = rMax + pad;

        StringBuilder pts = new StringBuilder();
        for (int i = 0; i < n; i++) {
            pts.append(num(sx(prices[i], lo, hi), 2)).append(',')
                    .append(num(sy(revenues[i], yLo, yHi), 2)).append(' ');
        }

        double markX = sx(analysis.offerPrice(), lo, hi);
        double markY = sy(analysis.revenueAtOffer(), yLo, yHi);

        String caption = analysis.interiorRevenueOptimum()
                ? "Revenue peaks at an offer price of %s per 100.".formatted(
                        num(analysis.revenueMaximisingPrice(), 4))
                : "Elasticity %s at the offer price, so %s and revenue has no interior maximum."
                        .formatted(num(analysis.elasticity(), 4), analysis.revenueDirection());

        return """
                <h3>%s: revenue against offer price</h3>
                <figure>
                <svg viewBox="0 0 %d %d" role="img" aria-label="Revenue against offer price">
                <line class="axis" x1="%d" y1="%d" x2="%d" y2="%d"/>
                <line class="axis" x1="%d" y1="%d" x2="%d" y2="%d"/>
                <polyline class="curve" points="%s"/>
                <circle class="mark" cx="%s" cy="%s" r="4"/>
                <text class="tick" x="%d" y="%d" text-anchor="middle">offer price per 100</text>
                </svg>
                <figcaption>%s The marked point is the valued clean price, where the curve is
                calibrated to the supplied baseline volume.</figcaption>
                </figure>
                """.formatted(
                esc(analysis.bondId()),
                SVG_W, SVG_H,
                PLOT_X, PLOT_Y, PLOT_X, PLOT_Y + PLOT_H,
                PLOT_X, PLOT_Y + PLOT_H, PLOT_X + PLOT_W, PLOT_Y + PLOT_H,
                pts.toString().trim(),
                num(markX, 2), num(markY, 2),
                PLOT_X + PLOT_W / 2, SVG_H - 6,
                caption);
    }

    private static double sx(double v, double lo, double hi) {
        return PLOT_X + (v - lo) / (hi - lo) * PLOT_W;
    }

    private static double sy(double v, double lo, double hi) {
        return PLOT_Y + (hi - v) / (hi - lo) * PLOT_H;
    }

    private static String cell(double v, int dp) {
        return "<td>" + num(v, dp) + "</td>";
    }

    private static String num(double v, int dp) {
        return String.format(Locale.ROOT, "%." + dp + "f", v);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
