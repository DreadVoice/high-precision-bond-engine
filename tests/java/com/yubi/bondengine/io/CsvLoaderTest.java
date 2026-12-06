package com.yubi.bondengine.io;

import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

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

    @ParameterizedTest
    @MethodSource("raggedButReadableFiles")
    @DisplayName("REGRESSION: raggedness that cannot change a value is read, not refused")
    void raggednessThatCannotChangeAValueIsRead(String name, String header, String row)
            throws IOException {
        Path p = write(name, header, row);

        List<TermSheet> sheets = TermSheetCsvLoader.load(p);

        assertEquals(1, sheets.size(), name + " must load");
        assertEquals(LocalDate.of(2029, 1, 15), sheets.get(0).maturityDate(),
                "an earlier revision demanded an exact field count in both directions, which "
                        + "refused a single trailing comma anywhere in a file. Excel and pandas "
                        + "both emit one, so that was the likeliest way this engine would refuse "
                        + "an evaluator's own export, and it guarded nothing: a cell that is "
                        + "absent means what an empty cell means when columns carry names");
    }

    static Stream<Arguments> raggedButReadableFiles() {
        String header = "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,"
                + "business_day_convention,end_of_month";
        String row = "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,NONE,false";
        return Stream.of(
                Arguments.of("trailing-comma-row.csv", header, row + ","),
                Arguments.of("trailing-comma-header.csv", header + ",", row),
                Arguments.of("absent-optional-tail.csv", header,
                        "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000"),
                Arguments.of("unnamed-optional-columns.csv", header + ",isin,rating", row),
                Arguments.of("excel-byte-order-mark.csv", "\uFEFF" + header, row));
    }

    @Test
    @DisplayName("REGRESSION: a surplus non-empty cell belongs to no column, so the row is refused")
    void aSurplusValueIsRefused() throws IOException {
        Path p = write("surplus.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value,"
                        + "business_day_convention,end_of_month",
                "X,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000,NONE,false,SURPLUS");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));

        assertTrue(e.getMessage().contains("carries 10 values")
                        && e.getMessage().contains("names only 9"),
                "a value nobody can address means the row has shifted, and the message must say "
                        + "which direction rather than blaming truncation. Got: " + e.getMessage());
    }

    @Test
    @DisplayName("REGRESSION: a row short of a required column is named, not silently defaulted")
    void aRowMissingARequiredColumnIsNamed() throws IOException {
        Path p = write("short.csv",
                "id,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                "X,2024-01-15");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));

        assertTrue(e.getMessage().contains("maturity_date"),
                "tolerating short rows is only safe because anything actually needed is still "
                        + "reported by name. Got: " + e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "X,\"Govt of India, 5% 2030,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,1000",
            "X,Govt,2024-01-15,2029-01-15,0.08,SEMI_ANNUAL,ACT/ACT,\"1000"
    })
    @DisplayName("REGRESSION: a quote left open is an error, including in the final field")
    void anUnterminatedQuoteIsAnError(String row) throws IOException {
        Path p = write("unterminated.csv",
                "id,name,issue_date,maturity_date,coupon_rate,frequency,day_count,face_value",
                row);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TermSheetCsvLoader.load(p));

        assertTrue(e.getMessage().contains("never closed"),
                "the old splitter swallowed the rest of the row into one cell and, for the final "
                        + "field, left the count unchanged so nothing noticed. Got: "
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
