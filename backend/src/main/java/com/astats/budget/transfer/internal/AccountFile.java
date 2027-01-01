package com.astats.budget.transfer.internal;

import com.astats.budget.account.SettingsBackup;
import com.astats.budget.category.CategoryBackup;
import com.astats.budget.transaction.TransactionBackup;
import java.util.List;

/** The content of an account export, checked by {@link AccountFileReader}. The ids are those of the file. */
public record AccountFile(
        SettingsBackup.Values settings,
        List<CategoryBackup.Stored> categories,
        List<TransactionBackup.Stored> transactions) {

    static final String FORMAT = "budget-cloud-export";

    /** Increase it when older versions of the app would misread the file, and keep reading all older ones. */
    static final int VERSION = 1;

    public AccountFile {
        categories = List.copyOf(categories);
        transactions = List.copyOf(transactions);
    }
}
