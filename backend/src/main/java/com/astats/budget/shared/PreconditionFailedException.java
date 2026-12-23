package com.astats.budget.shared;

/** 412: the {@code If-Match} version is stale (AD11). */
public final class PreconditionFailedException extends DomainException {

    private static final long serialVersionUID = 1L;

    public PreconditionFailedException() {
        super("precondition-failed");
    }

    public PreconditionFailedException(String code) {
        super(code);
    }
}
