package com.astats.budget.shared.web;

import com.astats.budget.shared.PreconditionFailedException;

/** Optimistic concurrency over HTTP (AD11): the {@code ETag} of a resource is its quoted version. */
public final class ETags {

    private ETags() {}

    public static String of(long version) {
        return "\"" + version + "\"";
    }

    /**
     * The version a client wants to change. The contract's pattern has already checked the format; a
     * number too large for a version can't be current either.
     */
    public static long version(String ifMatch) {
        try {
            return Long.parseLong(ifMatch.substring(1, ifMatch.length() - 1));
        } catch (NumberFormatException tooLarge) {
            throw new PreconditionFailedException();
        }
    }
}
