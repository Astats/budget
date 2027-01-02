package com.astats.budget.transfer.internal;

import io.micrometer.observation.annotation.Observed;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The errors of an import as a CSV file. It has none of the wrong values, only where they are. */
@Service
@Observed
public class ImportErrorsCsv {

    private static final List<String> COLUMNS = List.of("row", "column", "error");

    private final ImportService imports;

    ImportErrorsCsv(ImportService imports) {
        this.imports = imports;
    }

    /** Writes while it reads, as {@link TransactionCsv#write}. */
    public void write(UUID importId, OutputStream out) throws IOException {
        Writer buffer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        CsvWriter csv = new CsvWriter(buffer);
        csv.line(COLUMNS);
        try {
            imports.forEachError(importId, error -> write(error, csv));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        buffer.flush();
    }

    private static void write(ImportJob.ErrorAt error, CsvWriter csv) {
        try {
            csv.line(List.of(
                    Integer.toString(error.row()),
                    error.error().column().apiValue(),
                    error.error().code().apiValue()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
