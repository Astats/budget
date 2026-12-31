package com.astats.budget.transfer.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.DecimalStyle;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.UnprocessableEntityException;
import com.astats.budget.transfer.internal.RowError.Code;
import com.astats.budget.transfer.internal.RowError.Column;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamSource;

/** Reads a CSV file row by row, in our own format or that of the Monefy app (BUILD_PLAN §4.4, §4.4.1). */
final class CsvFileReader {

    static final int MAX_ROWS = 50_000;

    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private static final List<String> REQUIRED_COLUMNS = List.of("date", "kind", "amount", "currency", "category");

    /** {@code currency} is there twice, so these columns are found by their position. */
    private static final List<String> MONEFY_COLUMNS =
            List.of("date", "account", "category", "amount", "currency", "converted amount", "currency", "description");

    private static final DateTimeFormatter ISO_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter MONEFY_DATE =
            DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

    /**
     * Digits in groups, as Monefy writes amounts from 1,000. No zero in front: {@code 0,500} would be a decimal comma. Six
     * groups are more than any amount that we accept.
     */
    private static final Pattern MONEFY_THOUSANDS = Pattern.compile("[1-9][0-9]{0,2}(,[0-9]{3}){1,6}(|[.][0-9]*)");

    /** How to understand a row, once the first one has told the format. */
    private interface Layout {

        FileFormat format();

        int columns();

        FileRow read(int number, CSVRecord cells);
    }

    private CsvFileReader() {}

    /**
     * Passes every row on, right or wrong, and skips empty ones.
     *
     * @throws UnprocessableEntityException if the file as a whole can't be read, possibly after some rows
     */
    static FileFormat read(InputStreamSource file, Consumer<FileRow> action) throws IOException {
        try {
            char delimiter = delimiter(file);
            CSVFormat csv = CSVFormat.RFC4180
                    .builder()
                    .setDelimiter(delimiter)
                    .setIgnoreEmptyLines(false) // they count for the row numbers
                    .get();
            try (BufferedReader text = open(file);
                    CSVParser rows = csv.parse(new CellLimitReader(text, delimiter))) {
                return read(rows.iterator(), delimiter, action);
            }
        } catch (UncheckedIOException e) { // from the iterator
            throw problem(Objects.requireNonNull(e.getCause()));
        } catch (IOException e) {
            throw problem(e);
        }
    }

    private static FileFormat read(Iterator<CSVRecord> rows, char delimiter, Consumer<FileRow> action) {
        Layout layout = null;
        int count = 0;
        while (rows.hasNext()) {
            CSVRecord row = rows.next();
            if (row.stream().allMatch(String::isBlank)) {
                continue;
            }
            if (layout == null) {
                layout = layout(row, delimiter);
                continue;
            }
            count++;
            if (count > MAX_ROWS) {
                throw new UnprocessableEntityException("csv-too-many-rows");
            }
            int number = Math.toIntExact(row.getRecordNumber());
            action.accept(hasMoreCellsThan(layout.columns(), row) ? tooManyCells(number) : layout.read(number, row));
        }
        if (layout == null) {
            throw new UnprocessableEntityException("csv-empty");
        }
        if (count == 0) {
            throw new UnprocessableEntityException("csv-no-rows");
        }
        return layout.format();
    }

    /** A decoder made like this fails on bytes that aren't UTF-8. The default one would replace them. */
    private static BufferedReader open(InputStreamSource file) throws IOException {
        BufferedReader text =
                new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8.newDecoder()));
        text.mark(1);
        if (text.read() != BYTE_ORDER_MARK) {
            text.reset();
        }
        return text;
    }

    /** The more frequent one in the first line with text. No name of a column contains either. */
    private static char delimiter(InputStreamSource file) throws IOException {
        try (BufferedReader text = open(file)) {
            String line = text.readLine();
            while (line != null && line.isBlank()) {
                line = text.readLine();
            }
            if (line == null) {
                throw new UnprocessableEntityException("csv-empty");
            }
            long semicolons = line.chars().filter(c -> c == ';').count();
            long commas = line.chars().filter(c -> c == ',').count();
            return semicolons > commas ? ';' : ',';
        }
    }

    private static Layout layout(CSVRecord header, char delimiter) {
        List<String> names = header.stream()
                .map(name -> name.trim().toLowerCase(Locale.ROOT))
                .toList();
        if (names.equals(MONEFY_COLUMNS)) {
            return new MonefyLayout(delimiter);
        }
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            positions.putIfAbsent(names.get(i), i);
        }
        if (!positions.keySet().containsAll(REQUIRED_COLUMNS)) {
            throw new UnprocessableEntityException("csv-missing-columns");
        }
        return new OwnLayout(names.size(), Map.copyOf(positions), delimiter);
    }

    /** Most likely a delimiter in a text without quotes. Reading on would cut the text off or mix up the columns. */
    private static boolean hasMoreCellsThan(int columns, CSVRecord row) {
        return row.stream().skip(columns).anyMatch(cell -> !cell.isBlank());
    }

    private static FileRow tooManyCells(int number) {
        return new FileRow.Invalid(number, List.of(new RowError(Column.ROW, Code.TOO_MANY_CELLS)));
    }

    private static String cell(CSVRecord row, @Nullable Integer position) {
        return position != null && position < row.size() ? row.get(position) : "";
    }

    /** A decimal comma is possible only if commas don't separate the cells. */
    private static DecimalStyle style(String amount, char delimiter) {
        return delimiter == ';' && amount.indexOf(',') >= 0 ? DecimalStyle.COMMA : DecimalStyle.DOT;
    }

    private static FileRow row(
            int number,
            RowValidator validator,
            @Nullable UUID id,
            @Nullable Kind kind,
            @Nullable AmountMinor amount,
            @Nullable CurrencyCode currency,
            @Nullable String category,
            @Nullable LocalDate date,
            @Nullable String note) {
        if (!validator.errors().isEmpty()
                || kind == null
                || amount == null
                || currency == null
                || category == null
                || date == null
                || note == null) {
            return new FileRow.Invalid(number, validator.errors());
        }
        return new FileRow.Valid(number, id, kind, amount, currency, category, date, note);
    }

    private static RuntimeException problem(IOException e) {
        return switch (e) {
            case CharacterCodingException notUtf8 -> new UnprocessableEntityException("csv-not-text");
            case CSVException quotes -> new UnprocessableEntityException("csv-malformed");
            default -> new UncheckedIOException(e);
        };
    }

    private record OwnLayout(int columns, Map<String, Integer> positions, char delimiter) implements Layout {

        @Override
        public FileFormat format() {
            return FileFormat.BUDGET_CLOUD;
        }

        @Override
        public FileRow read(int number, CSVRecord cells) {
            RowValidator check = new RowValidator();
            LocalDate date = check.date(cell(cells, "date"), ISO_DATE);
            Kind kind = check.kind(cell(cells, "kind"));
            String amountText = cell(cells, "amount");
            CurrencyCode currency = check.currency(cell(cells, "currency"));
            AmountMinor amount = check.amount(amountText, currency, style(amountText, delimiter));
            String category = check.category(unescape(cell(cells, "category")));
            String note = check.note(unescape(cell(cells, "note")));
            UUID id = check.id(cell(cells, "id"));
            return row(number, check, id, kind, amount, currency, category, date, note);
        }

        private String cell(CSVRecord cells, String column) {
            return CsvFileReader.cell(cells, positions.get(column));
        }

        /** Undoes {@link CsvWriter#escape}. */
        private static String unescape(String cell) {
            return cell.startsWith("'") ? cell.substring(1) : cell;
        }
    }

    private record MonefyLayout(char delimiter) implements Layout {

        @Override
        public FileFormat format() {
            return FileFormat.MONEFY;
        }

        @Override
        public int columns() {
            return MONEFY_COLUMNS.size();
        }

        /** Not read: the account (1) and the converted amount with its currency (5, 6). */
        @Override
        public FileRow read(int number, CSVRecord cells) {
            RowValidator check = new RowValidator();
            LocalDate date = check.date(cell(cells, 0), MONEFY_DATE);
            String category = check.category(cell(cells, 2));
            CurrencyCode currency = check.currency(cell(cells, 4));
            String signed = cell(cells, 3).trim();
            boolean negative = signed.startsWith("-");
            String unsigned = negative ? signed.substring(1) : signed;
            AmountMinor amount = unsigned.startsWith("-") // "--5" isn't an amount without the sign that we forbid
                    ? check.error(Column.AMOUNT, Code.INVALID)
                    : check.amount(withoutThousands(unsigned), currency, style(unsigned, delimiter));
            String note = check.note(cell(cells, 7).trim());
            return row(
                    number, check, null, negative ? Kind.EXPENSE : Kind.INCOME, amount, currency, category, date, note);
        }

        /** Only if commas separate the cells. In the other files they are decimal ones. */
        private String withoutThousands(String amount) {
            return delimiter == ',' && MONEFY_THOUSANDS.matcher(amount).matches() ? amount.replace(",", "") : amount;
        }
    }
}
