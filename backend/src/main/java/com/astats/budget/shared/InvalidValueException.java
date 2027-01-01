package com.astats.budget.shared;

/** 400 {@code validation-failed}: a value within a file is missing or not allowed. */
public final class InvalidValueException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final String field;
    private final String fieldCode;

    /**
     * @param field where it is, such as {@code transactions[12].date}
     * @param fieldCode as in the contract's {@code FieldError.code}
     */
    public InvalidValueException(String field, String fieldCode) {
        super("validation-failed");
        this.field = field;
        this.fieldCode = fieldCode;
    }

    public String field() {
        return field;
    }

    public String fieldCode() {
        return fieldCode;
    }
}
