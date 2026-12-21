package com.astats.budget.shared;

/** 422: well-formed but breaks a domain rule, e.g. {@code date-range-too-long}. */
public final class UnprocessableEntityException extends DomainException {

    private static final long serialVersionUID = 1L;

    public UnprocessableEntityException(String code) {
        super(code);
    }
}
