package com.astats.budget.transfer.internal;

import com.astats.budget.shared.UnprocessableEntityException;
import java.io.FilterReader;
import java.io.IOException;
import java.io.Reader;

/**
 * Refuses rows with very many cells while they are read. The CSV parser has a whole row in memory, as one object per
 * cell, so a file of 5 MB with nothing but commas would need many times its size.
 */
final class CellLimitReader extends FilterReader {

    static final int MAX_CELLS = 1_000;

    private final char delimiter;
    private int cells = 1;
    private boolean cellStart = true;
    private boolean quoted;
    /** After a quote that ended the quoted part, unless another one follows: two of them are a quote in the text. */
    private boolean quoteEnded;

    CellLimitReader(Reader in, char delimiter) {
        super(in);
        this.delimiter = delimiter;
    }

    @Override
    public int read() throws IOException {
        int c = super.read();
        if (c >= 0) {
            count((char) c);
        }
        return c;
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        int read = super.read(buffer, offset, length);
        for (int i = offset; i < offset + read; i++) {
            count(buffer[i]);
        }
        return read;
    }

    /** Quotes have a meaning only around a whole cell, as for the parser. */
    private void count(char c) {
        if (quoted) {
            quoted = c != '"';
            quoteEnded = !quoted;
            return;
        }
        if (c == '"' && (cellStart || quoteEnded)) {
            quoted = true;
            cellStart = false;
        } else if (c == delimiter) {
            cells++;
            if (cells > MAX_CELLS) {
                throw new UnprocessableEntityException("csv-malformed");
            }
            cellStart = true;
        } else if (c == '\n' || c == '\r') {
            cells = 1;
            cellStart = true;
        } else {
            cellStart = false;
        }
        quoteEnded = false;
    }
}
