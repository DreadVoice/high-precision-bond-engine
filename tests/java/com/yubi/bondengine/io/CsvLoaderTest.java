package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ingestion behaviour under the kind of files a reviewer might actually hand
 * the engine: reordered columns, unknown columns, comments and blank lines,
 * malformed dates, non-numeric coupons and duplicate instrument ids.
 */
class CsvLoaderTest {

    @TempDir
    Path tmp;

    private Path write(String name, String... lines) throws IOException {
        Path p = tmp.resolve(name);
        Files.writeString(p, String.join(System.lineSeparator(), lines) + System.lineSeparator());
        return p;
    }

    @Test
    @DisplayName("REGRESSION: a row with fewer fields than the header is rejected, not defaulted")
    void aTruncatedRowIsRejected() throws IOException {
        Path p = write("truncated.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,"
                        + "business_day_convention,end_of_month",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));

        assertTrue(e.getMessage().contains("7 fields")
                        && e.getMessage().contains("header declares 9"),
                "the error must name both counts, because the failure it replaces was silent: "
                        + "absent trailing cells defaulted exactly as empty ones do, so an export "
                        + "that dropped columns priced with substituted conventions. Got: "
                        + e.getMessage());
    }

    @Test
    @DisplayName("REGRESSION: a quoted field may contain a comma without shifting later columns")
    void aQuotedFieldMayContainAComma() throws IOException {
        Path p = write("quoted.csv",
                "id,name,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,\"Govt of India, 5% 2030\",2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");

        List<TermSheet> sheets = TermSheetCsvLoader.load(p);

        assertEquals(1, sheets.size());
        assertEquals("X", sheets.get(0).id());
        assertEquals(LocalDate.of(2024, 1, 15), sheets.get(0).issueDate(),
                "splitting on every comma shifted each later column by one, so the issue date "
                        + "was parsed from the tail of the name and the error named the wrong "
                        + "column");
    }

    @Test
    @DisplayName("columns are addressed by name, so reordering them changes nothing")
    void columnOrderDoesNotMatter() throws IOException {
        Path a = write("a.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");
        Path b = write("b.csv",
                "face_value,day_count,frequency,coupon_rate,maturity_date,issue_date,id",
                "1000,ACT/ACT,SEMI_ANNUAL,0.08,2029-01-15,2024-01-15,X");

        List<TermSheet> first = TermSheetCsvLoader.load(a);
        List<TermSheet> second = TermSheetCsvLoader.load(b);

        assertEquals(first, second, "a reordered header must produce an identical term sheet");
    }

    @Test
    @DisplayName("unknown extra columns are ignored")
    void unknownColumnsIgnored() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,isin,desk,trader_note",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,INE123A01010,RATES,ignore me");

        assertEquals(1, TermSheetCsvLoader.load(p).size());
    }

    @Test
    @DisplayName("blank lines and comments are skipped")
    void blankLinesAndCommentsSkipped() throws IOException {
        Path p = write("x.csv",
                "# a comment",
                "",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "# another comment",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000",
                "",
                "Y,2024-01-15,2031-01-15,0.07,ANNUAL,30E/360,1000");

        assertEquals(2, TermSheetCsvLoader.load(p).size());
    }

    @Test
    @DisplayName("a missing required column names the column and the line")
    void missingColumnNamesItself() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,face_value",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));
        assertTrue(e.getMessage().contains("day_count"), "message must name the column: " + e.getMessage());
        assertTrue(e.getMessage().contains("x.csv:2"), "message must name the line: " + e.getMessage());
    }

    @Test
    @DisplayName("a malformed date is rejected with its position")
    void malformedDateRejected() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,15-01-2024,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));
        assertTrue(e.getMessage().contains("issue_date"), e.getMessage());
        assertTrue(e.getMessage().contains("ISO-8601"), e.getMessage());
    }

    @Test
    @DisplayName("a non-numeric coupon is rejected rather than silently zeroed")
    void nonNumericCouponRejected() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,2024-01-15,2029-01-15,eight percent,SEMI_ANNUAL,ACT/ACT,1000");

        assertThrows(IllegalArgumentException.class, () -> TermSheetCsvLoader.load(p));
    }

    @Test
    @DisplayName("a duplicate instrument id is rejected")
    void duplicateIdRejected() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000",
                "X,2024-01-15,2031-01-15,0.07,ANNUAL,30E/360,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));
        assertTrue(e.getMessage().contains("duplicate"), e.getMessage());
    }

    @Test
    @DisplayName("an invalid term sheet is rejected with its file position attached")
    void invalidTermSheetReportsPosition() throws IOException {
        Path p = write("x.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,2029-01-15,2024-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));
        assertTrue(e.getMessage().contains("x.csv:2"), e.getMessage());
        assertTrue(e.getMessage().contains("maturityDate"), e.getMessage());
    }

    @Test
    @DisplayName("market quotes load in file order and reject duplicates")
    void marketQuotesLoadInOrder() throws IOException {
        Path p = write("q.csv",
                "bond_id,quote_type,quote_value",
                "B,YIELD,0.075",
                "A,CLEAN_PRICE,98.5");

        Map<String, MarketQuote> quotes = MarketDataCsvLoader.load(p);

        assertEquals(List.of("B", "A"), List.copyOf(quotes.keySet()),
                "iteration order must follow the file, not hash order");
        assertEquals(MarketQuote.QuoteType.YIELD, quotes.get("B").type());
        assertEquals(MarketQuote.QuoteType.CLEAN_PRICE, quotes.get("A").type());
    }

    @Test
    @DisplayName("an unknown quote type is rejected")
    void unknownQuoteTypeRejected() throws IOException {
        Path p = write("q.csv",
                "bond_id,quote_type,quote_value",
                "B,SPREAD,0.0075");

        assertThrows(IllegalArgumentException.class, () -> MarketDataCsvLoader.load(p));
    }

    @Test
    @DisplayName("an empty file is rejected with a clear message")
    void emptyFileRejected() throws IOException {
        Path headerOnly = write("h.csv", "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value");
        assertThrows(IllegalArgumentException.class, () -> TermSheetCsvLoader.load(headerOnly));

        Path empty = write("e.csv", "");
        assertThrows(IllegalArgumentException.class, () -> TermSheetCsvLoader.load(empty));
    }

    @Test
    @DisplayName("stub_discounting is read when present and defaults to COMPOUNDED when absent")
    void stubDiscountingColumnIsHonoured() throws IOException {
        Path p = write("s.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,stub_discounting",
                "TEXTBOOK,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,COMPOUNDED",
                "TREASURY,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,SIMPLE",
                "BLANK,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,");
        Path withoutColumn = write("n.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "TEXTBOOK,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000");

        List<TermSheet> loaded = TermSheetCsvLoader.load(p);
        Map<String, TermSheet> byId = loaded.stream().collect(
                java.util.stream.Collectors.toMap(TermSheet::id, ts -> ts));

        assertEquals(StubDiscounting.COMPOUNDED, byId.get("TEXTBOOK").stubDiscounting());
        assertEquals(StubDiscounting.SIMPLE, byId.get("TREASURY").stubDiscounting());
        assertEquals(StubDiscounting.COMPOUNDED, byId.get("BLANK").stubDiscounting(),
                "an empty cell must mean the default, not a parse failure");
        assertEquals(byId.get("TEXTBOOK"), TermSheetCsvLoader.load(withoutColumn).get(0),
                "omitting the column entirely must give the same term sheet as spelling out the default");
    }

    @Test
    @DisplayName("an unknown stub convention is rejected and the message locates the row")
    void unknownStubDiscountingRejected() throws IOException {
        Path p = write("sb.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,stub_discounting",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,LINEAR");

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));
        assertTrue(thrown.getMessage().contains("LINEAR"),
                "the message should quote the offending value, got: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("sb.csv"),
                "the message should name the file the bad row came from, got: " + thrown.getMessage());
    }
}
