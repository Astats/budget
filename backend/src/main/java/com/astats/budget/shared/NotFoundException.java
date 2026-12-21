package com.astats.budget.shared;

/** 404: the resource does not exist **or belongs to another user** (never reveal which). */
public final class NotFoundException extends DomainException {

    private static final long serialVersionUID = 1L;

    public NotFoundException() {
        super("not-found");
    }

    public NotFoundException(String code) {
        super(code);
    }
}
