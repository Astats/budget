package com.astats.budget.transfer.internal;

import com.astats.budget.shared.MoneyFormatter;
import com.astats.budget.transaction.TransactionReader;
import com.astats.budget.transaction.TransactionReader.Row;
import com.astats.budget.transaction.TransactionSelection;
import io.micrometer.observation.annotation.Observed;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.stereotype.Service;

/** The current user's transactions as a CSV file (BUILD_PLAN §4.4). */
@Service
@Observed
public class TransactionCsv {

    private static final List<String> COLUMNS = List.of("date", "kind", "amount", "currency", "category", "note", "id");

    private final TransactionReader transactions;

    TransactionCsv(TransactionReader transactions) {
        this.transactions = transactions;
    }

    /** Writes while it reads, so after a failure {@code out} has received the beginning of the file. */
    public void write(TransactionSelection selection, OutputStream out) throws IOException {
        Writer buffer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        CsvWriter csv = new CsvWriter(buffer);
        csv.line(COLUMNS);
        try {
            transactions.forEach(selection, row -> write(row, csv));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        buffer.flush();
    }

    private static void write(Row row, CsvWriter csv) {
        try {
            csv.line(List.of(
                    row.date().toString(),
                    row.kind().apiValue(),
                    MoneyFormatter.format(row.amount(), row.currency()),
                    row.currency().code(),
                    row.category(),
                    row.note(),
                    row.id().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
