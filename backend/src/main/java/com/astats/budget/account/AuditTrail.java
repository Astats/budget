package com.astats.budget.account;

/** Where other modules record what a user did with their data (SECURITY.md T13). */
public interface AuditTrail {

    /** Records an event of the current user, in the caller's transaction if there is one. */
    void record(AuditEvent event);
}
