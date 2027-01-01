package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.astats.budget.shared.Kind;
import com.astats.budget.shared.UnprocessableEntityException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.InputStreamSource;

/** Both formats of BUILD_PLAN §4.4 and §4.4.1, with the files in test-data/csv. */
class CsvFileReaderTest {

    private static final String OWN = "date,kind,amount,currency,category,note,id\n";
    private static final String MONEFY =
            "date,account,category,amount,currency,converted amount,currency,description\n";

    private record Result(FileFormat format, List<FileRow> rows) {

        /** "row column code" of every error. */
        List<String> errors() {
            return rows.stream()
                    .filter(FileRow.Invalid.class::isInstance)
                    .map(FileRow.Invalid.class::cast)
                    .flatMap(row -> row.errors().stream()
                            .map(error -> row.number() + " " + error.column().apiValue() + " "
                                    + error.code().apiValue()))
                    .toList();
        }

        List<FileRow.Valid> valid() {
            return rows.stream()
                    .filter(FileRow.Valid.class::isInstance)
                    .map(FileRow.Valid.class::cast)
                    .toList();
        }

        FileRow.Valid only() {
            assertThat(errors()).isEmpty();
            assertThat(rows).hasSize(1);
            return valid().getFirst();
        }
    }

    // --- our own format --------------------------------------------------------------------------

    @Test
    @DisplayName("amounts get the decimals of their currency")
    void basic() throws IOException {
        Result result = file("valid-basic");

        assertThat(result.format()).isEqualTo(FileFormat.BUDGET_CLOUD);
        assertThat(result.valid())
                .extracting(
                        FileRow.Valid::number,
                        row -> row.kind().apiValue(),
                        row -> row.amount().value(),
                        row -> row.currency().code(),
                        FileRow.Valid::category,
                        FileRow.Valid::note)
                .containsExactly(
                        tuple(2, "income", 350_000L, "EUR", "Salary", "March salary"),
                        tuple(3, "expense", 120_000L, "EUR", "Housing", "Rent"),
                        tuple(4, "expense", 4_550L, "EUR", "Food", "Groceries"),
                        tuple(5, "expense", 1_500L, "JPY", "Food", "Sushi in yen"),
                        tuple(6, "expense", 2_125L, "KWD", "Transport", "Taxi"));
        assertThat(result.valid().getFirst().date()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(result.valid().getFirst().id()).isNull();
    }

    @Test
    @DisplayName("semicolons with decimal commas; a quoted semicolon belongs to the text")
    void semicolons() throws IOException {
        assertThat(file("valid-semicolon-decimal-comma").valid())
                .extracting(row -> row.amount().value(), FileRow.Valid::note)
                .containsExactly(tuple(350_000L, "Alga"), tuple(1_250L, "Kafija; ar pienu"), tuple(120_000L, "Īre"));
        assertThat(own("date;kind;amount;currency;category\n2026-03-01;expense;12.50;EUR;Food")
                        .only()
                        .amount()
                        .value())
                .as("a point works there too")
                .isEqualTo(1_250);
    }

    @Test
    @DisplayName("a byte order mark, CRLF and any language")
    void encoding() throws IOException {
        assertThat(file("valid-bom-crlf").valid())
                .extracting(FileRow.Valid::note)
                .containsExactly("Lunch", "Dinner");
        assertThat(file("valid-unicode").valid())
                .extracting(FileRow.Valid::category, FileRow.Valid::note)
                .containsExactly(
                        tuple("Pārtika", "ā č ē ģ ī ķ ļ ņ š ū ž"), tuple("食品", "中文备注"), tuple("Food", "emoji 😀🍕"));
    }

    @Test
    @DisplayName("every error of every row is reported, and the good rows are kept")
    void mixedInvalid() throws IOException {
        Result result = file("mixed-invalid-rows");

        assertThat(result.errors())
                .containsExactly(
                        "3 date invalid",
                        "4 kind invalid",
                        "5 amount negative",
                        "6 amount invalid",
                        "7 currency invalid",
                        "8 category required",
                        "9 id invalid",
                        "10 date invalid",
                        "10 amount zero");
        assertThat(result.valid()).extracting(FileRow.Valid::note).containsExactly("ok 1", "ok 2");
    }

    @Test
    @DisplayName("ids are read, columns may come in any order and case, others are ignored")
    void columns() throws IOException {
        assertThat(file("duplicates-by-id").valid())
                .extracting(row -> String.valueOf(row.id()))
                .containsExactly("0192f0c1-7a3b-7c3d-8e4f-0000000000a1", "0192f0c1-7a3b-7c3d-8e4f-0000000000a2");
        assertThat(file("extra-columns").only().note()).isEqualTo("Lunch");
        FileRow.Valid row = own(" Category ,AMOUNT,date,bank,currency,Kind\nFood,1,2026-03-01,?,eur, Expense ")
                .only();
        assertThat(row.category()).isEqualTo("Food");
        assertThat(row.kind()).isEqualTo(Kind.EXPENSE);
        assertThat(row.currency().code()).isEqualTo("EUR");
        assertThat(row.note()).isEmpty();
    }

    @Test
    @DisplayName("one leading apostrophe is removed, and formulas are only text")
    void formulas() throws IOException {
        assertThat(file("formula-injection").valid())
                .extracting(FileRow.Valid::note)
                .containsExactly("=HYPERLINK(\"http://example.invalid\",\"x\")", "+SUM(1)", "@cmd", "-1");
        assertThat(own(OWN + "2026-03-01,expense,1,EUR,'=Food,''quoted,").only())
                .extracting(FileRow.Valid::category, FileRow.Valid::note)
                .containsExactly("=Food", "'quoted");
    }

    @Test
    @DisplayName("a note may have 500 characters, not counting the escape character")
    void longFields() throws IOException {
        assertThat(file("long-field").errors()).containsExactly("2 note too-long");
        String longest = "x".repeat(500);
        assertThat(own(OWN + "2026-03-01,expense,1,EUR,Food,'" + longest + ",")
                        .only()
                        .note())
                .isEqualTo(longest);
        assertThat(own(OWN + "2026-03-01,expense,1,EUR," + "c".repeat(51) + ",,")
                        .errors())
                .containsExactly("2 category too-long");
        String digits = "1".repeat(501);
        assertThat(own(OWN + String.join(",", digits, digits, digits, digits, digits, "", digits))
                        .errors())
                .containsExactly(
                        "2 date too-long",
                        "2 kind too-long",
                        "2 currency too-long",
                        "2 amount too-long",
                        "2 category too-long",
                        "2 id invalid");
    }

    @DisplayName("cells that can't be right")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "2026-3-1,expense,1,EUR,Food,,                  | 2 date invalid",
                "01/03/2026,expense,1,EUR,Food,,                | 2 date invalid",
                "0000-01-01,expense,1,EUR,Food,,                | 2 date invalid",
                "2026-03-01,expense,1.234,EUR,Food,,            | 2 amount too-many-decimals",
                "2026-03-01,expense,1.5,JPY,Food,,              | 2 amount too-many-decimals",
                "2026-03-01,expense,99999999999999999,EUR,Food,,| 2 amount too-large",
                "2026-03-01,expense,\"1,50\",EUR,Food,,         | 2 amount invalid",
                "2026-03-01,expense,\"1,000.00\",EUR,Food,,     | 2 amount invalid",
                "2026-03-01,expense,1,EUR,Food,,1-1-1-1-1       | 2 id invalid",
                "2026-03-01,expense,1,EUR,Food,a,,rest          | 2 row too-many-cells",
                "2026-03-01,expense,1,EUR,\"a\u0007b\",,        | 2 category invalid",
                "2026-03-01,expense,1,EUR,Food,a\u0007b,        | 2 note invalid",
            })
    void invalidCells(String row, String error) throws IOException {
        assertThat(own(OWN + row).errors()).containsExactly(error);
    }

    @Test
    @DisplayName("missing cells at the end are empty ones, and additional empty ones don't matter")
    void numberOfCells() throws IOException {
        assertThat(own(OWN + "2026-03-01,expense,1,EUR").errors()).containsExactly("2 category required");
        assertThat(own(OWN + "2026-03-01,expense,1,EUR,Food,,,,").only().category())
                .isEqualTo("Food");
    }

    @Test
    @DisplayName("row numbers are those of a spreadsheet: blank lines count, line breaks in a text don't")
    void rowNumbers() throws IOException {
        Result result =
                own("\n" + OWN + "2026-03-01,expense,1,EUR,Food,\"two\nlines\",\n\n,,,,,,\nx,expense,1,EUR,Food,,\n\n");

        assertThat(result.valid()).extracting(FileRow.Valid::note).containsExactly("two\nlines");
        assertThat(result.valid().getFirst().number()).isEqualTo(3);
        assertThat(result.errors()).containsExactly("6 date invalid");
    }

    // --- the file as a whole ---------------------------------------------------------------------

    @DisplayName("files that can't be read at all")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"missing-columns, csv-missing-columns", "header-only, csv-no-rows", "empty, csv-empty"})
    void unreadableFiles(String name, String code) {
        assertRefused(new FileSystemResource(path(name)), code);
    }

    @DisplayName("contents that can't be read at all")
    @ParameterizedTest(name = "{1}")
    @CsvSource(
            quoteCharacter = '`',
            delimiter = '|',
            value = {
                "`\n \n`                                                    | csv-empty",
                "`;;`                                                       | csv-empty",
                "`{\"not\": \"csv\"}`                                       | csv-missing-columns",
                "`date,kind,amount,currency,category\n2026-03-01,\"open`    | csv-malformed",
                "`date,kind,amount,currency,category\n2026-03-01,\"a\"b,1`  | csv-malformed",
            })
    void unreadableContents(String text, String code) {
        assertRefused(bytes(text, StandardCharsets.UTF_8), code);
    }

    @DisplayName("bytes that aren't UTF-8 text are refused, not replaced")
    @ParameterizedTest
    @ValueSource(strings = {"windows-1257", "UTF-16LE"})
    void otherEncodings(String charset) {
        String text = OWN + "2026-03-01,expense,1,EUR,Pārtika,,";
        InputStreamSource file = bytes(text, Charset.forName(charset));

        // UTF-16 without its mark is valid UTF-8 with zeros until the first letter outside of ASCII.
        assertThatThrownBy(() -> CsvFileReader.read(file, row -> {}))
                .isInstanceOf(UnprocessableEntityException.class)
                .extracting("code")
                .isIn("csv-not-text", "csv-missing-columns");
    }

    @Test
    @DisplayName("50,000 rows are read, one more is refused")
    void numberOfRows() throws IOException {
        String row = "2026-03-01,expense,1,EUR,Food,,\n";
        assertThat(own(OWN + row.repeat(50_000)).rows()).hasSize(50_000);
        assertRefused(bytes(OWN + row.repeat(50_001), StandardCharsets.UTF_8), "csv-too-many-rows");
    }

    @Test
    @DisplayName("1,000 cells in a row are read, one more is refused, also after a quoted line break")
    void numberOfCellsInARow() throws IOException {
        String header = "date,kind,amount,currency,category";
        String cells = "2026-03-01,expense,1,EUR,Food";
        String more = ",x".repeat(995);
        assertThat(own(header + more + "\n" + (cells + more + "\n").repeat(3)).rows())
                .hasSize(3);
        // Commas and quotes within a text are no cells.
        assertThat(own(header + ",note\n" + cells + ",\"" + ",\"\"".repeat(160) + "\"")
                        .errors())
                .isEmpty();
        assertThat(own(header + ",note\n" + (cells + ",5\" pipe\n").repeat(500)).errors())
                .isEmpty();
        assertRefused(bytes(header + more + ",x\n" + cells, StandardCharsets.UTF_8), "csv-malformed");
        assertRefused(bytes(header + "\n" + "\"\n\",,,,,,,,,".repeat(200), StandardCharsets.UTF_8), "csv-malformed");
    }

    @Test
    @DisplayName("a failure to read is no fault of the file")
    void brokenStream() {
        var broken = new IOException("disk");
        InputStreamSource file = () -> {
            throw broken;
        };

        assertThatThrownBy(() -> CsvFileReader.read(file, row -> {}))
                .isInstanceOf(UncheckedIOException.class)
                .hasCause(broken);
    }

    // --- Monefy ----------------------------------------------------------------------------------

    @Test
    @DisplayName("Monefy: the sign becomes the kind, dates are day first, texts are trimmed, the first currency counts")
    void monefy() throws IOException {
        Result result = file("monefy-basic");

        assertThat(result.format()).isEqualTo(FileFormat.MONEFY);
        assertThat(result.errors()).isEmpty();
        assertThat(result.valid())
                .extracting(
                        row -> row.date().toString(),
                        row -> row.kind().apiValue(),
                        row -> row.amount().value(),
                        row -> row.currency().code(),
                        FileRow.Valid::category,
                        FileRow.Valid::note)
                .containsExactly(
                        tuple("2016-10-02", "expense", 560L, "EUR", "Transport", "Bus ticket"),
                        tuple("2016-10-03", "expense", 1_235L, "EUR", "Pārtika", "Žāvētas ķiršu ogas"),
                        tuple("2016-10-03", "expense", 1_235L, "EUR", "Pārtika", "Žāvētas ķiršu ogas"),
                        tuple("2016-10-05", "expense", 2_000L, "EUR", "Gifts", ""),
                        tuple("2016-10-06", "income", 5_000L, "EUR", "Gifts", "From grandmother"),
                        tuple("2016-10-10", "income", 95_050L, "EUR", "Salary", "Salary, October"),
                        tuple("2016-10-31", "expense", 1_500L, "USD", "Transport", "Taxi"),
                        tuple("2016-11-01", "expense", 300L, "EUR", "Food", "'t was good"),
                        tuple("2016-11-02", "expense", 123_450L, "EUR", "Food", "Party"),
                        tuple("2016-11-03", "income", 250_000L, "EUR", "Salary", "Bonus"));
    }

    @Test
    @DisplayName("Monefy: wrongly grouped digits and month-first dates are errors, never guesses")
    void monefyInvalid() throws IOException {
        Result result = file("monefy-mixed-invalid-rows");

        assertThat(result.errors())
                .containsExactly(
                        "3 date invalid",
                        "4 amount zero",
                        "5 amount invalid",
                        "6 amount invalid",
                        "7 category required",
                        "8 currency invalid",
                        "9 date invalid",
                        "9 amount too-many-decimals",
                        "10 row too-many-cells");
        assertThat(result.valid()).extracting(FileRow.Valid::note).containsExactly("ok 1", "ok 2");
    }

    @DisplayName("Monefy: commas between the thousands are left out")
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "2,500        | income  | 250000",
                "-1,000.00    | expense | 100000",
                "-12,345.6    | expense | 1234560",
                "1,234,567.89 | income  | 123456789"
            })
    void monefyThousands(String amount, String kind, long minor) throws IOException {
        FileRow.Valid row = own(MONEFY + "06/06/2017,Cash,Loan,\"" + amount + "\",EUR,1,EUR,Loan")
                .only();
        assertThat(row.kind().apiValue()).isEqualTo(kind);
        assertThat(row.amount().value()).isEqualTo(minor);
    }

    @DisplayName("Monefy: commas in any other place are errors, never guesses")
    @ParameterizedTest
    @ValueSource(
            strings = {
                "1,00",
                "0,500",
                "12,34.5",
                "1,0000",
                ",500",
                "1,234,56",
                "1234,567",
                "1,,000",
                "2,500,",
                "1.5,000",
                "--2,500",
                "1,000.555"
            })
    void monefyWrongGroups(String amount) throws IOException {
        assertThat(own(MONEFY + "06/06/2017,Cash,Loan,\"" + amount + "\",EUR,1,EUR,Loan")
                        .errors())
                .containsExactly("2 amount " + (amount.equals("1,000.555") ? "too-many-decimals" : "invalid"));
    }

    @Test
    @DisplayName("Monefy: with semicolons, commas are decimal ones, never thousands")
    void monefySemicolonsThousands() throws IOException {
        String header = MONEFY.replace(',', ';');
        assertThat(own(header + "02/10/2016;Cash;Food;2,500;EUR;1;EUR;x").errors())
                .containsExactly("2 amount too-many-decimals");
        assertThat(own(header + "02/10/2016;Cash;Food;1,000.00;EUR;1;EUR;x").errors())
                .containsExactly("2 amount invalid");
    }

    @Test
    @DisplayName("Monefy: with semicolons, decimal commas are read")
    void monefySemicolons() throws IOException {
        FileRow.Valid row = own(MONEFY.replace(',', ';') + "02/10/2016;Cash;Food;-5,6;EUR;-5,6;EUR;Lunch")
                .only();
        assertThat(row.amount().value()).isEqualTo(560);
    }

    @DisplayName("a header that is almost Monefy's isn't")
    @ParameterizedTest
    @ValueSource(
            strings = {
                "date,account,category,amount,currency,converted amount,currency",
                "date,account,category,amount,currency,converted amount,currency,description,more",
                "account,date,category,amount,currency,converted amount,currency,description"
            })
    void almostMonefy(String header) {
        assertRefused(
                bytes(header + "\n02/10/2016,Cash,Food,-5,EUR,-5,EUR,x", StandardCharsets.UTF_8),
                "csv-missing-columns");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static void assertRefused(InputStreamSource file, String code) {
        assertThatThrownBy(() -> CsvFileReader.read(file, row -> {}))
                .isInstanceOf(UnprocessableEntityException.class)
                .extracting("code")
                .isEqualTo(code);
    }

    private static Result file(String name) throws IOException {
        return read(new FileSystemResource(path(name)));
    }

    private static Path path(String name) {
        return Path.of("..", "test-data", "csv", name + ".csv");
    }

    private static Result own(String text) throws IOException {
        return read(bytes(text, StandardCharsets.UTF_8));
    }

    private static InputStreamSource bytes(String text, Charset charset) {
        return new ByteArrayResource(text.getBytes(charset));
    }

    private static Result read(InputStreamSource file) throws IOException {
        List<FileRow> rows = new ArrayList<>();
        FileFormat format = CsvFileReader.read(file, rows::add);
        return new Result(format, rows);
    }
}
