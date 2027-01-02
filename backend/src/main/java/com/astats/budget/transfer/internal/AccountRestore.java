package com.astats.budget.transfer.internal;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.account.SettingsBackup;
import com.astats.budget.category.CategoryBackup;
import com.astats.budget.category.CategoryNames;
import com.astats.budget.category.CategoryNames.Match;
import com.astats.budget.category.CategoryNames.Name;
import com.astats.budget.transaction.TransactionBackup;
import com.astats.budget.transaction.TransactionImport;
import io.micrometer.observation.annotation.Observed;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Brings the content of an account export back (BUILD_PLAN §4.5, ADR 0022): all of it, or nothing. */
@Service
@Observed
public class AccountRestore {

    private static final int BATCH = 1_000;

    public enum Mode {
        REPLACE,
        MERGE
    }

    public record Result(int addedCategories, int updatedCategories, int addedTransactions, int updatedTransactions) {}

    private final SettingsBackup settings;
    private final CategoryBackup categories;
    private final CategoryNames categoryNames;
    private final TransactionBackup transactions;
    private final TransactionImport limit;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    AccountRestore(
            SettingsBackup settings,
            CategoryBackup categories,
            CategoryNames categoryNames,
            TransactionBackup transactions,
            TransactionImport limit,
            AuditTrail audit,
            JdbcClient jdbc) {
        this.settings = settings;
        this.categories = categories;
        this.categoryNames = categoryNames;
        this.transactions = transactions;
        this.limit = limit;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /**
     * The ids of the file are only compared with those of the user's own rows.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException {@code export-inconsistent}, {@code
     *     too-many-categories} or {@code too-many-transactions}
     */
    @Transactional
    public Result restore(AccountFile file, Mode mode) {
        // Replacing can delete 1,000,000 transactions in one statement; the usual limit is 5 s.
        jdbc.sql("SET LOCAL statement_timeout = '60s'").update();
        requireDistinctNames(file.categories());
        categories.lock();
        boolean replace = mode == Mode.REPLACE;
        if (replace) {
            transactions.deleteAll();
            categories.deleteAll();
            settings.overwrite(file.settings());
        }
        CategoryBackup.Restored restored =
                replace ? categories.add(file.categories()) : categories.merge(file.categories());
        int added = 0;
        int updated = 0;
        List<TransactionBackup.Stored> rows = file.transactions();
        for (int start = 0; start < rows.size(); start += BATCH) {
            List<TransactionBackup.Stored> batch = rows.subList(start, Math.min(start + BATCH, rows.size())).stream()
                    .map(transaction -> withCategory(transaction, restored.ids()))
                    .toList();
            if (replace) {
                transactions.add(batch);
                added += batch.size();
            } else {
                TransactionBackup.Merged merged = transactions.merge(batch);
                added += merged.added();
                updated += merged.updated();
            }
        }
        categories.settle(restored.ids().values());
        limit.requireWithinLimit();
        audit.record(AuditEvent.DATA_RESTORED);
        return new Result(restored.added(), restored.updated(), added, updated);
    }

    /** Only the database knows which names are the same for its unique index. */
    private void requireDistinctNames(List<CategoryBackup.Stored> all) {
        List<Name> active = all.stream()
                .filter(category -> category.deletedAt() == null)
                .map(category -> new Name(category.kind(), category.name()))
                .toList();
        long distinct = categoryNames.find(active).values().stream()
                .map(Match::key)
                .distinct()
                .count();
        AccountFileReader.requireConsistent(distinct == active.size());
    }

    private static TransactionBackup.Stored withCategory(TransactionBackup.Stored row, Map<UUID, UUID> ids) {
        return new TransactionBackup.Stored(
                row.id(),
                row.kind(),
                row.amount(),
                row.currency(),
                Objects.requireNonNull(ids.get(row.categoryId())),
                row.date(),
                row.note(),
                row.createdAt(),
                row.updatedAt(),
                row.deletedAt());
    }
}
