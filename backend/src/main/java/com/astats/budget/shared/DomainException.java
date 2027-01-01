package com.astats.budget.shared;

/**
 * Base of the exceptions modules throw for expected failures. The web layer maps each subclass to
 * an HTTP status and a problem-details body (AD12) carrying {@link #code()}, a stable, translatable
 * kebab-case code. The message stays in the server log; clients never see it.
 */
public abstract sealed class DomainException extends RuntimeException
        permits InvalidValueException,
                NotFoundException,
                ConflictException,
                PreconditionFailedException,
                PreconditionRequiredException,
                UnprocessableEntityException {

    private static final long serialVersionUID = 1L;

    private final String code;

    DomainException(String code) {
        super(code);
        if (!isKebabCase(code)) {
            throw new IllegalArgumentException("problem code must be kebab-case: " + code);
        }
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** Lower-case letters and digits in words joined by single hyphens: [a-z0-9]+(-[a-z0-9]+)*. */
    static boolean isKebabCase(String code) {
        if (code.isEmpty() || code.startsWith("-") || code.endsWith("-") || code.contains("--")) {
            return false;
        }
        return code.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-');
    }
}
