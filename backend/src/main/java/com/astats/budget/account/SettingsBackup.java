package com.astats.budget.account;

import com.astats.budget.shared.CurrencyCode;

/** The current user's settings, for the module that exports and restores accounts. */
public interface SettingsBackup {

    /** Valid as in the contract's {@code Settings}. */
    record Values(CurrencyCode baseCurrency, String locale, String theme) {}

    Values read();

    /** Whatever they are now. */
    void overwrite(Values values);
}
