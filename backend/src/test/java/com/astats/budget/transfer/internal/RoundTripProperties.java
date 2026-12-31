package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import com.astats.budget.transaction.TransactionReader.Row;
import com.astats.budget.transaction.TransactionSelection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.time.api.Dates;
import org.springframework.core.io.ByteArrayResource;

/** What the app exports it must be able to import, whatever the texts are (BUILD_PLAN §4.4). */
class RoundTripProperties {

    /** Characters with a meaning in CSV files or spreadsheets, more often than random ones would be. */
    private static final char[] SPECIAL = "'\",;=+-@\t\r\n \u00A0\uFEFF".toCharArray();

    private static final TransactionSelection EVERYTHING = new TransactionSelection(null, List.of(), null, null, "");

    @Property(tries = 300)
    @Label("import(export(transactions)) == transactions")
    void roundTrip(@ForAll("ledgers") List<Row> ledger) throws IOException {
        var file = new ByteArrayOutputStream();
        new TransactionCsv((selection, action) -> ledger.forEach(action)).write(EVERYTHING, file);

        List<FileRow> rows = new ArrayList<>();
        CsvFileReader.read(new ByteArrayResource(file.toByteArray()), rows::add);

        assertThat(rows).hasSameSizeAs(ledger);
        for (int i = 0; i < rows.size(); i++) {
            Row row = ledger.get(i);
            assertThat(rows.get(i))
                    .isEqualTo(new FileRow.Valid(
                            i + 2,
                            row.id(),
                            row.kind(),
                            row.amount(),
                            row.currency(),
                            row.category(),
                            row.date(),
                            row.note()));
        }
    }

    @Provide
    Arbitrary<List<Row>> ledgers() {
        Arbitrary<UUID> ids = Arbitraries.create(UUID::randomUUID);
        Arbitrary<Kind> kinds = Arbitraries.of(Kind.class);
        Arbitrary<AmountMinor> amounts =
                Arbitraries.longs().between(AmountMinor.MIN, AmountMinor.MAX).map(AmountMinor::of);
        Arbitrary<CurrencyCode> currencies = Arbitraries.of("JPY", "EUR", "KWD").map(CurrencyCode::of);
        // As the API accepts them: no control characters, and names have no spaces around them.
        Arbitrary<String> names = texts(50)
                .map(name -> name.replaceAll("[\\x00-\\x1F\\x7F]", "").trim())
                .filter(name -> !name.isEmpty());
        Arbitrary<String> notes = texts(500);
        Arbitrary<LocalDate> dates = Dates.dates().between(LocalDate.of(1, 1, 1), LocalDate.of(9999, 12, 31));
        return Combinators.combine(ids, kinds, amounts, currencies, names, dates, notes)
                .as(Row::new)
                .list()
                .ofMinSize(1)
                .ofMaxSize(20);
    }

    private static Arbitrary<String> texts(int maxLength) {
        return Arbitraries.strings()
                .withChars(SPECIAL)
                .withCharRange('a', 'e')
                .withCharRange('\u0100', '\u017F')
                .withCharRange('\u4E00', '\u4E20')
                .ofMaxLength(maxLength);
    }
}
