package com.astats.budget.shared;

/** 428: {@code If-Match} is required but missing (AD11). */
public final class PreconditionRequiredException extends DomainException {

    private static final long serialVersionUID = 1L;

    public PreconditionRequiredException() {
        super("precondition-required");
    }

    public PreconditionRequiredException(String code) {
        super(code);
    }
}
