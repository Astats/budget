package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import com.astats.budget.transaction.TransactionReader;
import com.astats.budget.transaction.TransactionReader.Row;
import com.astats.budget.transaction.TransactionSelection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The file format of BUILD_PLAN §4.4, byte for byte. */
class TransactionCsvTest {

    private static final String HEADER = "\uFEFFdate,kind,amount,currency,category,note,id\r\n";
    private static final UUID ID = UUID.fromString("0192f0c1-7a3b-7c3d-8e4f-000000000001");
    private static final TransactionSelection EVERYTHING = new TransactionSelection(null, List.of(), null, null, "");

    @Test
    @DisplayName("a byte order mark, the columns, CRLF line ends and an amount without sign")
    void format() throws IOException {
        assertThat(export(row("EUR", 123_456, "Food", "Lunch"), row("EUR", 5, "Food", "")))
                .isEqualTo(HEADER + "2026-03-01,expense,1234.56,EUR,Food,Lunch," + ID + "\r\n"
                        + "2026-03-01,expense,0.05,EUR,Food,," + ID + "\r\n");
    }

    @Test
    @DisplayName("no transactions: only the columns")
    void empty() throws IOException {
        assertThat(export()).isEqualTo(HEADER);
    }

    @DisplayName("amounts have the decimals of their currency")
    @ParameterizedTest(name = "{1} {0} -> {2}")
    @CsvSource({"JPY, 1500, 1500", "KWD, 1, 0.001", "EUR, 10000000000000, 100000000000.00"})
    void amounts(String currency, long minor, String expected) throws IOException {
        assertThat(export(row(currency, minor, "Food", ""))).contains(",expense," + expected + "," + currency + ",");
    }

    @DisplayName("SEC-W10: a cell that could be a formula, or starts with an apostrophe, gets an apostrophe")
    @ParameterizedTest
    @ValueSource(
            strings = {
                "=1+1",
                "+1",
                "-1",
                "@SUM(A1)",
                "\t1",
                "\r1",
                "'quoted",
                " =1",
                "  +1",
                " -1",
                "\n@x",
                " \t1",
                " 'x",
                "\u00A0=1",
                "\u2003=1",
                "\uFEFF=1",
                "="
            })
    void escapes(String text) throws IOException {
        assertThat(CsvWriter.escape(text)).isEqualTo("'" + text);
        String quotes = text.matches("(?s).*[\r\n].*") ? "\"" : "";
        String cell = quotes + "'" + text + quotes;
        assertThat(export(row("EUR", 100, text, text))).contains(",EUR," + cell + "," + cell + "," + ID);
    }

    @DisplayName("other cells stay as they are")
    @ParameterizedTest
    @ValueSource(strings = {"plain", "1-2", "a=b", "it's", " x", "\nx", "\u0101\u010D\u0113 \u4E2D\u6587 \uD83C\uDF55"})
    void leavesOthers(String text) {
        assertThat(CsvWriter.escape(text)).isEqualTo(text);
    }

    /** What the import does (BUILD_PLAN §4.4): it removes one leading apostrophe. */
    @Property
    void escapingIsReversible(@ForAll String text) {
        String escaped = CsvWriter.escape(text);
        assertThat(escaped.startsWith("'") ? escaped.substring(1) : escaped).isEqualTo(text);
    }

    @DisplayName("commas, quotes and line breaks are quoted (RFC 4180), Unicode isn't")
    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '`',
            value = {
                "`a,b`, `\"a,b\"`",
                "`say \"hi\"`, `\"say \"\"hi\"\"\"`",
                "`one\ntwo`, `\"one\ntwo\"`",
                "`one\r\ntwo`, `\"one\r\ntwo\"`",
                "`=HYPERLINK(\"x\",\"y\")`, `\"'=HYPERLINK(\"\"x\"\",\"\"y\"\")\"`",
                "`\u0101\u010D \u4E2D \uD83C\uDF55; x`, `\u0101\u010D \u4E2D \uD83C\uDF55; x`"
            })
    void quotes(String note, String cell) throws IOException {
        assertThat(export(row("EUR", 100, "Food", note))).endsWith(",Food," + cell + "," + ID + "\r\n");
    }

    @Test
    @DisplayName("a client that went away stops the reading with the original exception")
    void clientGone() {
        var gone = new IOException("broken pipe");
        var out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw gone;
            }
        };
        TransactionReader endless = (selection, action) -> {
            while (true) {
                action.accept(row("EUR", 100, "Food", "Lunch"));
            }
        };

        assertThatThrownBy(() -> new TransactionCsv(endless).write(EVERYTHING, out))
                .isSameAs(gone);
    }

    private static Row row(String currency, long minor, String category, String note) {
        return new Row(
                ID,
                Kind.EXPENSE,
                AmountMinor.of(minor),
                CurrencyCode.of(currency),
                category,
                LocalDate.of(2026, 3, 1),
                note);
    }

    private static String export(Row... rows) throws IOException {
        var out = new ByteArrayOutputStream();
        new TransactionCsv((selection, action) -> List.of(rows).forEach(action)).write(EVERYTHING, out);
        return out.toString(StandardCharsets.UTF_8);
    }
}
