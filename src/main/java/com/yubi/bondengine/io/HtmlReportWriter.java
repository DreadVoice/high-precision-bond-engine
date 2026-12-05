package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.CurveValuation;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandCurve;
import com.yubi.bondengine.elasticity.ElasticityCalculator;
import com.yubi.bondengine.pricing.BondPricer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders a self-contained HTML valuation report with inline SVG charts.
 *
 * <p>No CDN, no templating engine, no server, no build step for the web
 * layer. The report is a single file that opens from disk, which keeps the
 * user-interface requirement answered without adding a deployment surface the
 * challenge never asked for.
 *
 * <p>The file carries its own data. Every valuation is inlined as JSON in a
 * script element, which is what a fetch would otherwise have to retrieve and
 * is the reason no server is needed: fetch is blocked on file:// URLs, so a
 * report that loaded its data over HTTP would be the only thing in this
 * project that could not simply be opened. The inlined document is a superset
 * of valuations.json, carrying the conventions per instrument that
 * valuations.json does not, and valuations.json itself is left untouched so
 * that the golden hash keeps covering exactly what it covered before.
 *
 * <p>Conventions are taken from the term sheet at the same position as the
 * result, not from a lookup by identifier, and the identifier map is only the
 * fallback for a caller that did not supply them in step. Keying on the
 * identifier is the obvious way to write this and it is wrong: two
 * instruments differing only in stub convention share an identifier, the map
 * keeps whichever was loaded last, and both rows in the report then claim the
 * same convention while the engine has correctly priced them differently. A
 * mislabelled convention in a pricing report is worse than a missing one.
 *
 * <p>--static-report omits both script elements entirely. The result is not
 * a degraded report, it is the same document a reviewer would get with
 * scripting disabled, which is the whole report as it stood before any of
 * this existed. Offering it is cheaper than asking anyone to trust that the
 * progressive-enhancement claim holds.
 *
 * <p>The script layer is progressive enhancement, not a rendering engine.
 * Java writes the complete table and the static charts unconditionally, so
 * with scripting disabled the file is the report it was before this existed.
 * The script replaces the static chart block with an interactive one on boot.
 *
 * <p>What the script is permitted to compute is deliberately narrow: the
 * price/yield power sum, and formatting. Every discount exponent it uses was
 * computed by this engine and emitted per cash flow, so the day counts, the
 * rolls, the end-of-month rule and the stub handling are never reimplemented
 * in the browser. PayloadSufficiencyTest runs that same sum over the emitted
 * text and asserts it reproduces the engine's own price, which is what makes
 * three lines of JavaScript reviewable rather than merely small.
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
    static final int MAX_FLOW_PAYLOAD_BYTES = 4 * 1024 * 1024;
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
        write(path, valuationDate, sheets, results, demand, curve, true);
    }

    public static void write(Path path, LocalDate valuationDate, List<TermSheet> sheets,
                             List<PricingResult> results, List<DemandAnalysis> demand,
                             List<CurveValuation> curve, boolean interactive) {
        String html = render(valuationDate, sheets, results, demand, curve, interactive);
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
        return render(valuationDate, sheets, results, demand, curve, true);
    }

    static String render(LocalDate valuationDate, List<TermSheet> sheets, List<PricingResult> results,
                         List<DemandAnalysis> demand, List<CurveValuation> curve, boolean interactive) {
        StringBuilder body = new StringBuilder(8192);

        body.append("<div class=\"tw\" id=\"portfolio-wrap\"><table id=\"portfolio\"><thead><tr>")
                .append("<th data-k=\"s\">Instrument</th><th data-k=\"n\">Clean</th>")
                .append("<th data-k=\"n\">Accrued</th><th data-k=\"n\">Dirty</th>")
                .append("<th data-k=\"n\">YTM</th><th data-k=\"n\">Mac. Dur.</th>")
                .append("<th data-k=\"n\">Mod. Dur.</th><th data-k=\"n\">DV01</th>")
                .append("<th data-k=\"n\">Convexity</th><th data-k=\"n\">WAL (yr)</th>")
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
        body.append("</tbody></table></div>");
        body.append("<p class=\"note\">Prices are per 100 of face value. YTM is shown in percent; "
                + "DV01 is the price change per basis point, per 100 of face.</p>");

        int charted = Math.min(MAX_CHARTED_BONDS, results.size());
        body.append("<div id=\"static-charts\">");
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
        body.append("</div>");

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
                    --pos: #a32d2d; --neg: #185fa5; --hover: #f4f4f1;
                  }
                  :root:not([data-theme="light"]) {
                    @media (prefers-color-scheme: dark) {
                      --bg: #16161a; --surface: #1e1e23; --text: #ececf0; --muted: #9a9aa4;
                      --border: #2e2e36; --accent: #7aa7e8; --accent-soft: #2a3b55; --grid: #292932;
                      --pos: #f09595; --neg: #85b7eb; --hover: #24242b;
                    }
                  }
                  * { box-sizing: border-box; }
                  body {
                    margin: 0; padding: 32px 16px 64px; background: var(--bg); color: var(--text);
                    font: 15px/1.55 ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif;
                  }
                  main { max-width: 1100px; margin: 0 auto; }
                  h1, h2, h3, .sub, .note, figcaption, .conv { max-width: 760px; }
                  h1 { font-size: 22px; letter-spacing: -0.01em; margin: 0 0 4px; }
                  h2 { font-size: 15px; font-weight: 600; margin: 32px 0 8px; }
                  .sub { color: var(--muted); font-size: 13px; margin: 0 0 28px; }
                  .tw { overflow-x: auto; background: var(--surface); border: 1px solid var(--border);
                        border-radius: 8px; }
                  table { width: 100%%; border-collapse: collapse; font-variant-numeric: tabular-nums;
                          font-size: 13px; background: var(--surface); }
                  th, td { padding: 6px 9px; text-align: right; border-bottom: 1px solid var(--border); }
                  th { background: var(--accent-soft); font-weight: 600; font-size: 11px;
                       text-align: right; white-space: nowrap; position: sticky; top: 0; z-index: 1; }
                  td.pos { color: var(--pos); } td.neg { color: var(--neg); }
                  th:first-child, td.id { text-align: left; }
                  td.id { white-space: nowrap; }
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
                  body.js th[data-k] { cursor: pointer; user-select: none; }
                  body.js th[data-k]:hover { color: var(--accent); }
                  body.js th[aria-sort] { color: var(--accent); }
                  body.js #portfolio tbody tr { cursor: pointer; }
                  body.js #portfolio tbody tr:hover { background: var(--hover); }
                  body.js #portfolio tbody tr.sel { background: var(--accent-soft); }
                  #portfolio tbody tr:focus-visible { outline: 2px solid var(--accent);
                        outline-offset: -2px; }
                  body.js .tw.tall { max-height: 70vh; overflow: auto; }
                  .detail h4 { font-size: 13px; font-weight: 600; margin: 16px 0 6px; }
                  .sched { max-height: 320px; overflow: auto; margin-top: 8px; }
                  .sched th.left, .sched td.id { text-align: left; }
                  .sched tfoot td { border-top: 1px solid var(--line); font-weight: 600;
                    background: var(--accent-soft); }
                  .sched tfoot tr:last-child td { font-weight: 400; color: var(--muted); }
                  .bar { display: flex; gap: 10px; align-items: center; margin: 0 0 10px;
                         flex-wrap: wrap; }
                  .bar input { height: 30px; width: 260px; padding: 0 9px; font: inherit;
                         font-size: 13px; color: var(--text); background: var(--surface);
                         border: 1px solid var(--border); border-radius: 6px; }
                  .bar input:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
                  .bar .hint { color: var(--muted); font-size: 12px; }
                  .detail { margin: 18px 0 0; padding: 14px 16px; background: var(--surface);
                         border: 1px solid var(--border); border-radius: 8px; }
                  .detail h3 { font-size: 15px; font-weight: 600; margin: 0 0 2px; }
                  .conv { color: var(--muted); font-size: 12px; margin: 0 0 12px; }
                  .metrics { display: grid; gap: 8px; margin: 0 0 14px;
                         grid-template-columns: repeat(auto-fit, minmax(112px, 1fr)); }
                  .metric { background: var(--bg); border-radius: 6px; padding: 7px 9px; }
                  .metric span { display: block; color: var(--muted); font-size: 11px; }
                  .metric b { font-weight: 500; font-size: 14px;
                         font-variant-numeric: tabular-nums; }
                  .metric b.pos { color: var(--pos); } .metric b.neg { color: var(--neg); }
                  .detail figure { margin: 0; }
                  @media (max-width: 640px) { body { padding: 20px 16px 48px; } }
                  @media print {
                    body { padding: 0; background: #fff; color: #000; }
                    body.js .bar, body.js #static-charts { display: none; }
                    main { max-width: none; }
                    th { background: #eee; color: #000; }
                    .tw, .detail, figure { border-color: #999; }
                    .metric { background: #f4f4f4; }
                    .tw.tall { max-height: none; overflow: visible; }
                    .sched { max-height: none; overflow: visible; }
                  }
                </style>
                </head>
                <body>
                <main>
                <h1>Bond Valuation Report</h1>
                <p class="sub">Valuation date %s &middot; %d instrument(s) &middot; deterministic run</p>
                %s
                </main>
                %s
                </body>
                </html>
                """.formatted(valuationDate, results.size(), body,
                interactive ? scripts(valuationDate, sheets, results, demand, curve) : "");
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
        out.append("<div class=\"tw\"><table><thead><tr>")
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
        out.append("</tbody></table></div>");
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
        out.append("<div class=\"tw\"><table><thead><tr>")
                .append("<th data-k=\"s\">Instrument</th><th data-k=\"n\">Curve clean</th>")
                .append("<th data-k=\"n\">Quoted clean</th><th data-k=\"n\">Basis</th>")
                .append("<th data-k=\"n\">Curve YTM</th><th data-k=\"n\">Quoted YTM</th>")
                .append("<th data-k=\"n\">Spread (bp)</th>")
                .append("</tr></thead><tbody>");
        for (CurveValuation c : curve) {
            out.append("<tr>")
                    .append("<td class=\"id\">").append(esc(c.bondId())).append("</td>")
                    .append(cell(c.curveCleanPrice(), 6))
                    .append(cell(c.quotedCleanPrice(), 6))
                    .append(cell(c.basisPer100(), 6))
                    .append(cell(c.curveImpliedYield() * 100.0, 4))
                    .append(cell(c.quotedYield() * 100.0, 4))
                    .append(signedCell(c.spreadBasisPoints(), 2))
                    .append("</tr>");
        }
        out.append("</tbody></table></div>");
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

    private static String scripts(LocalDate valuationDate, List<TermSheet> sheets,
                                  List<PricingResult> results, List<DemandAnalysis> demand,
                                  List<CurveValuation> curve) {
        return "<script type=\"application/json\" id=\"report-data\">"
                + payload(valuationDate, sheets, results, demand, curve)
                + "</script>\n<script>" + script() + "</script>";
    }

    private static String payload(LocalDate valuationDate, List<TermSheet> sheets,
                                  List<PricingResult> results, List<DemandAnalysis> demand,
                                  List<CurveValuation> curve) {
        Map<String, TermSheet> byId = new HashMap<>();
        for (TermSheet ts : sheets) {
            byId.put(ts.id(), ts);
        }
        boolean aligned = sheets.size() == results.size();
        for (int i = 0; aligned && i < sheets.size(); i++) {
            aligned = sheets.get(i).id().equals(results.get(i).bondId());
        }

        StringBuilder sb = new StringBuilder(4096 + 64 * results.size());
        sb.append("{\"valuationDate\":\"").append(valuationDate).append('"');
        sb.append(",\"flowBudgetBytes\":").append(MAX_FLOW_PAYLOAD_BYTES);
        sb.append(",\"instruments\":[");

        int flowBytes = 0;
        int withFlows = 0;
        for (int i = 0; i < results.size(); i++) {
            PricingResult r = results.get(i);
            TermSheet ts = aligned ? sheets.get(i) : byId.get(r.bondId());
            if (i > 0) {
                sb.append(',');
            }
            sb.append('{');
            jstr(sb, "id", r.bondId());
            if (ts != null) {
                jstr(sb, "frequency", ts.frequency().name());
                jint(sb, "periodsPerYear", discountingPeriodsPerYear(ts));
                jstr(sb, "dayCount", ts.dayCount().code());
                jstr(sb, "stub", ts.stubDiscounting().name());
                jstr(sb, "businessDayConvention", ts.businessDayConvention().name());
                jbool(sb, "endOfMonth", ts.endOfMonth());
                jstr(sb, "issueDate", ts.issueDate().toString());
                jstr(sb, "maturityDate", ts.maturityDate().toString());
                jnum(sb, "faceValue", ts.faceValue());
            }
            jnum(sb, "cleanPrice", r.cleanPrice());
            jnum(sb, "accruedInterest", r.accruedInterest());
            jnum(sb, "dirtyPrice", r.dirtyPrice());
            jnum(sb, "yieldToMaturity", r.yieldToMaturity());
            jnum(sb, "macaulayDuration", r.macaulayDuration());
            jnum(sb, "modifiedDuration", r.modifiedDuration());
            jnum(sb, "dv01", r.dv01());
            jnum(sb, "convexity", r.convexity());
            jnum(sb, "weightedAverageLife", r.weightedAverageLife());
            if (!r.cashFlows().isEmpty()) {
                jnum(sb, "couponRate", r.cashFlows().get(0).couponRate());
            }

            String flows = flowArray(r);
            if (flowBytes + flows.length() <= MAX_FLOW_PAYLOAD_BYTES) {
                sb.append("\"flows\":").append(flows);
                flowBytes += flows.length();
                withFlows++;
            } else {
                sb.append("\"flows\":null");
            }
            sb.append('}');
        }
        sb.append("],\"instrumentsWithFlows\":").append(withFlows);

        if (!curve.isEmpty()) {
            sb.append(",\"curve\":[");
            for (int i = 0; i < curve.size(); i++) {
                CurveValuation c = curve.get(i);
                if (i > 0) {
                    sb.append(',');
                }
                sb.append('{');
                jstr(sb, "bondId", c.bondId());
                jstr(sb, "currency", c.currency());
                jstr(sb, "curveAsOf", c.curveAsOf().toString());
                jnum(sb, "curveCleanPrice", c.curveCleanPrice());
                jnum(sb, "curveDirtyPrice", c.curveDirtyPrice());
                jnum(sb, "curveImpliedYield", c.curveImpliedYield());
                jnum(sb, "quotedCleanPrice", c.quotedCleanPrice());
                jnum(sb, "basisPer100", c.basisPer100());
                sb.append("\"spreadBasisPoints\":").append(num10(c.spreadBasisPoints()));
                sb.append('}');
            }
            sb.append(']');
        }

        if (!demand.isEmpty()) {
            sb.append(",\"demand\":[");
            for (int i = 0; i < demand.size(); i++) {
                DemandAnalysis d = demand.get(i);
                if (i > 0) {
                    sb.append(',');
                }
                sb.append('{');
                jstr(sb, "bondId", d.bondId());
                jstr(sb, "model", d.model().name());
                jnum(sb, "offerPrice", d.offerPrice());
                jnum(sb, "elasticity", d.elasticity());
                jnum(sb, "baselineVolume", d.baselineVolume());
                jnum(sb, "revenueAtOffer", d.revenueAtOffer());
                jbool(sb, "elastic", d.elastic());
                jstr(sb, "revenueDirection", d.revenueDirection());
                sb.append("\"revenueMaximisingPrice\":")
                        .append(d.interiorRevenueOptimum() ? num10(d.revenueMaximisingPrice()) : "null");
                sb.append('}');
            }
            sb.append(']');
        }

        return sb.append('}').toString();
    }

    private static String flowArray(PricingResult r) {
        List<CashFlow> flows = r.cashFlows();
        StringBuilder sb = new StringBuilder(flows.size() * 52 + 2);
        sb.append('[');
        for (int k = 0; k < flows.size(); k++) {
            CashFlow cf = flows.get(k);
            if (k > 0) {
                sb.append(',');
            }
            sb.append("[\"").append(cf.paymentDate()).append("\",")
                    .append(num10(cf.totalAmount())).append(',')
                    .append(num10(cf.periodsFromSettle())).append(']');
        }
        return sb.append(']').toString();
    }

    static int discountingPeriodsPerYear(TermSheet ts) {
        return ts.frequency().isZeroCoupon() ? 1 : ts.frequency().periodsPerYear();
    }

    private static String script() {
        try (InputStream in = HtmlReportWriter.class.getResourceAsStream("/report.js")) {
            if (in == null) {
                throw new IllegalStateException("report.js is not on the classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read report.js", e);
        }
    }

    private static void jstr(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":\"").append(jesc(value)).append("\",");
    }

    private static void jnum(StringBuilder sb, String name, double value) {
        sb.append('"').append(name).append("\":").append(num10(value)).append(',');
    }

    private static void jint(StringBuilder sb, String name, int value) {
        sb.append('"').append(name).append("\":").append(value).append(',');
    }

    private static void jbool(StringBuilder sb, String name, boolean value) {
        sb.append('"').append(name).append("\":").append(value).append(',');
    }

    private static String num10(double v) {
        if (!Double.isFinite(v)) {
            throw new IllegalArgumentException("refusing to emit non-finite value: " + v);
        }
        return String.format(Locale.ROOT, "%.10f", v);
    }

    private static String jesc(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '<' -> sb.append("\\u003c");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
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

    private static String signedCell(double v, int dp) {
        String cls = v > 0.0 ? " class=\"pos\"" : v < 0.0 ? " class=\"neg\"" : "";
        String sign = v > 0.0 ? "+" : v < 0.0 ? "\u2212" : "";
        return "<td" + cls + ">" + sign + num(Math.abs(v), dp) + "</td>";
    }

    private static String num(double v, int dp) {
        return String.format(Locale.ROOT, "%." + dp + "f", v);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
