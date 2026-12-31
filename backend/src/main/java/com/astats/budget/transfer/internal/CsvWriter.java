package com.astats.budget.transfer.internal;

import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Writes lines of the CSV format in BUILD_PLAN §4.4: RFC 4180, with cells that a spreadsheet doesn't run as a formula.
 * That holds if it splits the file at the commas. One that splits at semicolons sees other cells (ADR 0020).
 */
final class CsvWriter {

    /** Excel recognises UTF-8 only by this. */
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    /**
     * What a spreadsheet may take for a formula (OWASP, CSV injection), and the escape character itself: the
     * import removes one leading {@code '}, which must always be ours.
     */
    private static final Pattern NEEDS_ESCAPE =
            Pattern.compile("[\\s\\uFEFF]*[=+\\-@\\t\\r']", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern NEEDS_QUOTES = Pattern.compile("[,\"\\r\\n]");

    private final Writer out;

    /** Starts the file with a byte order mark. */
    CsvWriter(Writer out) throws IOException {
        this.out = out;
        out.write(BYTE_ORDER_MARK);
    }

    void line(List<String> cells) throws IOException {
        String separator = "";
        for (String cell : cells) {
            out.write(separator);
            out.write(quote(escape(cell)));
            separator = ",";
        }
        out.write("\r\n");
    }

    static String escape(String cell) {
        return NEEDS_ESCAPE.matcher(cell).lookingAt() ? "'" + cell : cell;
    }

    private static String quote(String cell) {
        return NEEDS_QUOTES.matcher(cell).find() ? '"' + cell.replace("\"", "\"\"") + '"' : cell;
    }
}
