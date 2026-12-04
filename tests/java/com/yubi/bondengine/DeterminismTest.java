package com.yubi.bondengine;

import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandSpec;
import com.yubi.bondengine.io.ElasticityCsvLoader;
import com.yubi.bondengine.io.JsonResultWriter;
import com.yubi.bondengine.io.MarketDataCsvLoader;
import com.yubi.bondengine.io.MarketQuote;
import com.yubi.bondengine.io.TermSheetCsvLoader;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reproducibility, asserted rather than claimed.
 *
 * <p>A valuation that cannot be reproduced six months later during an audit
 * is worthless however accurate it was when it was computed. So identical
 * inputs producing identical outputs is treated here as a first-class system
 * invariant with its own tests, not as an incidental property of the
 * arithmetic.
 *
 * <p>Three distinct things are checked: that a full pipeline run is byte-
 * stable against a committed golden hash, that output does not depend on the
 * ambient locale, and that no valuation code reads the system clock.
 */
class DeterminismTest {

    private static final LocalDate VALUATION_DATE = LocalDate.of(2026, 6, 15);

    @Test
    @DisplayName("INVARIANT: a full pipeline run is byte-identical to the committed golden hash")
    void sampleRunMatchesGoldenHash() throws Exception {
        String json = renderSampleRun();
        String actual = sha256(json);
        String expected = Files.readString(resource("/golden/sample-run.sha256"), StandardCharsets.UTF_8).trim();

        assertEquals(expected, actual,
                "the sample valuation changed. If the change was intended, regenerate the golden "
                        + "hash with `make golden` and commit it as part of the same change. "
                        + "If it was not, the engine's output just moved without anyone deciding so.");
    }

    @Test
    @DisplayName("INVARIANT: running the same pipeline twice produces identical bytes")
    void repeatedRunsAreIdentical() throws Exception {
        assertEquals(renderSampleRun(), renderSampleRun(),
                "two identical runs must produce identical output");
    }

    @Test
    @DisplayName("INVARIANT: output does not depend on the ambient locale")
    void outputIsLocaleIndependent() throws Exception {
        Locale original = Locale.getDefault();
        try {

            Locale.setDefault(Locale.GERMANY);
            String german = renderSampleRun();

            Locale.setDefault(Locale.US);
            String us = renderSampleRun();

            assertEquals(us, german, "locale must not reach the output");
            assertTrue(german.contains("100.0000000000"),
                    "numbers must use a decimal point regardless of locale");
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    @DisplayName("INVARIANT: no valuation code reads the system clock")
    void noSourceFileReadsTheClock() throws IOException {

        List<String> banned = List.of(
                "LocalDate.now(", "LocalDateTime.now(", "Instant.now(",
                "ZonedDateTime.now(", "new Date(", "System.currentTimeMillis(");

        Path sourceRoot = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(sourceRoot), "expected to run from the project root");

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String body = Files.readString(file, StandardCharsets.UTF_8);
                for (String token : banned) {
                    if (body.contains(token)) {
                        violations.add(file + " contains " + token);
                    }
                }
            }
        }

        assertEquals(List.of(), violations,
                "the valuation date must always be an explicit input: " + violations);
    }

    @Test
    @DisplayName("the CLI refuses to run without an explicit valuation date")
    void cliRequiresExplicitValuationDate() throws Exception {
        String termSheets = resource("/sample/termsheets.csv").toString();
        String marketData = resource("/sample/marketdata.csv").toString();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Main.run(new String[]{"--termsheets", termSheets, "--marketdata", marketData}));
        assertTrue(e.getMessage().contains("valuation-date"),
                "the missing option should be named: " + e.getMessage());
    }

    private static String renderSampleRun() throws Exception {
        List<TermSheet> termSheets = TermSheetCsvLoader.load(resource("/sample/termsheets.csv"));
        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(resource("/sample/marketdata.csv"));

        List<PricingResult> results = new ArrayList<>(termSheets.size());
        for (TermSheet ts : termSheets) {
            MarketQuote q = quotes.get(ts.id());
            assertTrue(q != null, "sample data must quote every instrument: " + ts.id());
            results.add(switch (q.type()) {
                case YIELD -> BondPricer.priceFromYield(ts, VALUATION_DATE, q.value());
                case CLEAN_PRICE -> BondPricer.priceFromCleanPrice(ts, VALUATION_DATE, q.value());
            });
        }
        Map<String, DemandSpec> specs = ElasticityCsvLoader.load(resource("/sample/elasticity.csv"));
        List<DemandAnalysis> demand = new ArrayList<>(results.size());
        for (PricingResult r : results) {
            DemandSpec spec = specs.get(r.bondId());
            assertTrue(spec != null, "sample data must supply demand for every instrument: " + r.bondId());
            demand.add(DemandAnalysis.of(spec, r.cleanPrice()));
        }
        return JsonResultWriter.render(results, demand);
    }

    @Test
    @DisplayName("INVARIANT: with no demand input the JSON is byte-identical to the no-demand build")
    void omittingDemandLeavesValuationOutputUnchanged() throws Exception {
        List<TermSheet> termSheets = TermSheetCsvLoader.load(resource("/sample/termsheets.csv"));
        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(resource("/sample/marketdata.csv"));

        List<PricingResult> results = new ArrayList<>(termSheets.size());
        for (TermSheet ts : termSheets) {
            MarketQuote q = quotes.get(ts.id());
            results.add(switch (q.type()) {
                case YIELD -> BondPricer.priceFromYield(ts, VALUATION_DATE, q.value());
                case CLEAN_PRICE -> BondPricer.priceFromCleanPrice(ts, VALUATION_DATE, q.value());
            });
        }

        assertEquals(JsonResultWriter.render(results), JsonResultWriter.render(results, List.of()),
                "an empty demand list must not change a single byte of the valuation output");
        assertTrue(!JsonResultWriter.render(results).contains("demand"),
                "the demand key must be absent, not present and empty");
    }

    private static Path resource(String name) throws URISyntaxException {
        var url = DeterminismTest.class.getResource(name);
        assertTrue(url != null, "missing test resource " + name);
        return Path.of(url.toURI());
    }

    private static String sha256(String s) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(s.getBytes(StandardCharsets.UTF_8)));
    }
}
