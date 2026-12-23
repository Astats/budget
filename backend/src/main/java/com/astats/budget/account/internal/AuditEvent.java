package com.astats.budget.account.internal;

/** The events of the {@code audit_log} table that the application writes so far. */
public enum AuditEvent {
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    LOGOUT,
    SESSION_EXPIRED,
    ACCOUNT_DELETED
}
