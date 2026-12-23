package com.astats.budget.shared;

/** 409: the request conflicts with current state, e.g. {@code category-name-taken}. */
public final class ConflictException extends DomainException {

    private static final long serialVersionUID = 1L;

    public ConflictException(String code) {
        super(code);
    }
}
