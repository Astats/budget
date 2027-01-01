package com.astats.budget.transfer.internal;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.category.CategoryNames;
import com.astats.budget.category.CategoryNames.Match;
import com.astats.budget.category.CategoryNames.Name;
import com.astats.budget.category.CategoryNames.Resolved;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.idempotency.IdempotencyKeys;
import com.astats.budget.transaction.TransactionImport;
import com.astats.budget.transaction.TransactionImport.Candidate;
import com.astats.budget.transaction.TransactionImport.NewRow;
import com.astats.budget.transfer.internal.ImportStore.Job;
import com.astats.budget.transfer.internal.ImportStore.Outcome;
import com.astats.budget.transfer.internal.ImportStore.Payload;
import com.astats.budget.transfer.internal.ImportStore.StagedRow;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.annotation.Observed;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports a CSV file in two steps: {@link #create} checks it and keeps its rows, {@link #commit} makes transactions of
 * them (BUILD_PLAN §4.4, ADR 0021). Nothing of a file is kept for longer than half an hour.
 */
@Service
@Observed
public class ImportService {

    static final Duration LIFETIME = Duration.ofMinutes(30);
    static final int BATCH = 1_000;

    private static final int PREVIEW_ROWS = 50;
    private static final int PREVIEW_ERRORS = 100;
    private static final int OK = 200;

    public record Options(boolean skipDuplicates, boolean createMissingCategories) {}

    public record Result(int imported, int skippedDuplicates, int skippedWithoutCategory, int createdCategories) {}

    /** What an idempotency key stands for. */
    private record CommitRequest(UUID id, Options options) {}

    private final ImportStore store;
    private final CategoryNames categories;
    private final TransactionImport transactions;
    private final IdempotencyKeys idempotencyKeys;
    private final AuditTrail audit;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;
    private final ImportMetrics metrics;

    ImportService(
            ImportStore store,
            CategoryNames categories,
            TransactionImport transactions,
            IdempotencyKeys idempotencyKeys,
            AuditTrail audit,
            CurrentUser currentUser,
            IdGenerator ids,
            Clock clock,
            ImportMetrics metrics) {
        this.store = store;
        this.categories = categories;
        this.transactions = transactions;
        this.idempotencyKeys = idempotencyKeys;
        this.audit = audit;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
        this.metrics = metrics;
    }

    /**
     * Reads the file twice.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException if the file as a whole can't be read
     */
    @Transactional
    public ImportJob create(String fileName, InputStreamSource file) {
        Timer.Sample start = metrics.start();
        UUID userId = currentUser.requireId();
        UUID id = ids.newId();
        Instant now = clock.instant();
        store.create(userId, id, fileName, now, now.plus(LIFETIME));
        var staging = new Staging(rows -> store.addRows(userId, id, rows));
        try {
            FileFormat format = CsvFileReader.read(file, staging::add);
            store.setSummary(userId, id, staging.finish(format));
        } catch (IOException e) {
            throw new UncheckedIOException(e); // a checked exception would commit the transaction
        }
        metrics.checked(start);
        return get(id);
    }

    @Transactional(readOnly = true)
    public ImportJob get(UUID id) {
        UUID userId = currentUser.requireId();
        Job job = find(userId, id);
        List<ImportJob.Row> rows =
                store.rows(userId, id, List.of(Outcome.VALID, Outcome.DUPLICATE), 0, PREVIEW_ROWS).stream()
                        .map(ImportService::toRow)
                        .toList();
        List<ImportJob.ErrorAt> errors = store.rows(userId, id, List.of(Outcome.INVALID), 0, PREVIEW_ERRORS).stream()
                .flatMap(row -> errorsOf(row).stream())
                .limit(PREVIEW_ERRORS)
                .toList();
        return new ImportJob(id, job.committed(), job.fileName(), job.expiresAt(), job.summary(), rows, errors);
    }

    @Transactional
    public void delete(UUID id) {
        if (!store.delete(currentUser.requireId(), id, clock.instant())) {
            throw new NotFoundException();
        }
    }

    /** For an answer that can't report a missing import any more once it has begun. */
    @Transactional(readOnly = true)
    public void requireExists(UUID id) {
        find(currentUser.requireId(), id);
    }

    @Transactional(readOnly = true)
    public void forEachError(UUID id, Consumer<ImportJob.ErrorAt> action) {
        store.forEachInvalid(currentUser.requireId(), id, row -> errorsOf(row).forEach(action));
    }

    /** With a key, repeating the request returns the first result. Without, it is a conflict. */
    @Transactional
    public Result commit(UUID id, Options options, @Nullable UUID idempotencyKey) {
        if (idempotencyKey == null) {
            return commit(id, options);
        }
        return idempotencyKeys.once(
                idempotencyKey,
                "commitImport",
                new CommitRequest(id, options),
                OK,
                Result.class,
                () -> commit(id, options));
    }

    private Result commit(UUID id, Options options) {
        Timer.Sample start = metrics.start();
        UUID userId = currentUser.requireId();
        store.lockJobs(userId);
        if (find(userId, id).committed()) {
            throw new ConflictException("import-already-committed");
        }
        List<Outcome> wanted = List.of(Outcome.VALID, Outcome.DUPLICATE);
        if (options.skipDuplicates()) {
            // For all rows before the first is added: equal rows in the file aren't duplicates of each other.
            markNewDuplicates(userId, id);
            wanted = List.of(Outcome.VALID);
        }
        Resolved resolved = resolve(store.categoryNames(userId, id, wanted), options.createMissingCategories());
        var counts = new Object() {
            int imported;
            int withoutCategory;
        };
        forEachBatch(userId, id, wanted, batch -> {
            List<NewRow> rows = new ArrayList<>();
            for (StagedRow row : batch) {
                Payload values = payloadOf(row);
                UUID categoryId = resolved.ids().get(new Name(values.kind(), values.category()));
                if (categoryId != null) {
                    rows.add(toNewRow(values, categoryId));
                }
            }
            transactions.add(rows);
            counts.imported += rows.size();
            counts.withoutCategory += batch.size() - rows.size();
        });
        transactions.requireWithinLimit();
        int duplicates = options.skipDuplicates() ? store.count(userId, id, Outcome.DUPLICATE) : 0;
        store.setCommitted(userId, id);
        audit.record(AuditEvent.IMPORT_COMMITTED);
        var result = new Result(counts.imported, duplicates, counts.withoutCategory, resolved.created());
        metrics.committed(start, result);
        return result;
    }

    /** Of all users if there is no current one. Returns how many. */
    @Transactional
    public int deleteExpired() {
        return store.deleteExpired(clock.instant());
    }

    /** Transactions may have been added since the upload, for example by another import of the same file. */
    private void markNewDuplicates(UUID userId, UUID id) {
        forEachBatch(userId, id, List.of(Outcome.VALID), batch -> {
            BitSet found = transactions.findDuplicates(
                    batch.stream().map(row -> toCandidate(payloadOf(row))).toList());
            if (!found.isEmpty()) {
                List<Integer> numbers =
                        found.stream().mapToObj(i -> batch.get(i).number()).toList();
                store.markDuplicates(userId, id, numbers);
            }
        });
    }

    /** Without the names that the user doesn't have, unless they shall be created. */
    private Resolved resolve(List<Name> names, boolean create) {
        if (create) {
            return categories.findOrCreate(names);
        }
        categories.hold();
        Map<Name, UUID> found = new HashMap<>();
        categories.find(names).forEach((name, match) -> {
            UUID categoryId = match.id();
            if (categoryId != null) {
                found.put(name, categoryId);
            }
        });
        return new Resolved(found, 0);
    }

    private void forEachBatch(UUID userId, UUID id, List<Outcome> outcomes, Consumer<List<StagedRow>> action) {
        int after = 0;
        while (true) {
            List<StagedRow> batch = store.rows(userId, id, outcomes, after, BATCH);
            if (batch.isEmpty()) {
                return;
            }
            action.accept(batch);
            after = batch.getLast().number();
        }
    }

    private Job find(UUID userId, UUID id) {
        return store.find(userId, id, clock.instant()).orElseThrow(NotFoundException::new);
    }

    private static Payload payloadOf(StagedRow row) {
        return Objects.requireNonNull(row.payload(), "payload of a valid row");
    }

    private static List<ImportJob.ErrorAt> errorsOf(StagedRow row) {
        return Objects.requireNonNull(row.errors(), "errors of an invalid row").stream()
                .map(error -> new ImportJob.ErrorAt(row.number(), error))
                .toList();
    }

    private static Candidate toCandidate(Payload values) {
        return new Candidate(
                values.id(),
                values.kind(),
                AmountMinor.of(values.amountMinor()),
                CurrencyCode.of(values.currency()),
                values.date(),
                values.note());
    }

    private static NewRow toNewRow(Payload values, UUID categoryId) {
        return new NewRow(
                values.kind(),
                AmountMinor.of(values.amountMinor()),
                CurrencyCode.of(values.currency()),
                categoryId,
                values.date(),
                values.note());
    }

    private static ImportJob.Row toRow(StagedRow row) {
        Payload values = payloadOf(row);
        return new ImportJob.Row(
                row.number(),
                values.kind(),
                values.amountMinor(),
                values.currency(),
                values.category(),
                values.date(),
                values.note(),
                row.outcome() == Outcome.DUPLICATE,
                values.newCategory());
    }

    /** Compares the rows of a file with the user's data, a batch at a time, and counts. */
    private final class Staging {

        private final Consumer<List<StagedRow>> save;
        private final List<FileRow> batch = new ArrayList<>();
        private final Map<Name, Match> known = new HashMap<>();
        private final NewCategories newCategories = new NewCategories();
        private int valid;
        private int duplicates;
        private int invalid;
        private int errors;
        private int validWithoutCategory;
        private int duplicatesWithoutCategory;

        Staging(Consumer<List<StagedRow>> save) {
            this.save = save;
        }

        void add(FileRow row) {
            batch.add(row);
            if (batch.size() == BATCH) {
                flush();
            }
        }

        ImportJob.Summary finish(FileFormat format) {
            flush();
            return new ImportJob.Summary(
                    format,
                    valid,
                    duplicates,
                    invalid,
                    errors,
                    validWithoutCategory,
                    duplicatesWithoutCategory,
                    newCategories.list());
        }

        private void flush() {
            List<FileRow.Valid> good = batch.stream()
                    .filter(FileRow.Valid.class::isInstance)
                    .map(FileRow.Valid.class::cast)
                    .toList();
            findCategories(good);
            BitSet stored = transactions.findDuplicates(good.stream()
                    .map(row ->
                            new Candidate(row.id(), row.kind(), row.amount(), row.currency(), row.date(), row.note()))
                    .toList());
            List<StagedRow> staged = new ArrayList<>();
            IntStream.range(0, good.size()).forEach(i -> staged.add(stage(good.get(i), stored.get(i))));
            for (FileRow row : batch) {
                if (row instanceof FileRow.Invalid bad) {
                    invalid++;
                    errors += bad.errors().size();
                    staged.add(new StagedRow(bad.number(), Outcome.INVALID, null, bad.errors()));
                }
            }
            save.accept(staged);
            batch.clear();
        }

        private void findCategories(List<FileRow.Valid> rows) {
            List<Name> unknown = rows.stream()
                    .map(row -> new Name(row.kind(), row.category()))
                    .distinct()
                    .filter(name -> !known.containsKey(name))
                    .toList();
            known.putAll(categories.find(unknown));
        }

        private StagedRow stage(FileRow.Valid row, boolean duplicate) {
            Match category = Objects.requireNonNull(known.get(new Name(row.kind(), row.category())));
            boolean missing = category.id() == null;
            if (duplicate) {
                duplicates++;
                duplicatesWithoutCategory += missing ? 1 : 0;
            } else {
                valid++;
                validWithoutCategory += missing ? 1 : 0;
            }
            if (missing) {
                newCategories.add(category.key(), row, duplicate);
            }
            var payload = new Payload(
                    row.id(),
                    row.kind(),
                    row.amount().value(),
                    row.currency().code(),
                    row.category(),
                    row.date(),
                    row.note(),
                    missing);
            return new StagedRow(row.number(), duplicate ? Outcome.DUPLICATE : Outcome.VALID, payload, null);
        }
    }
}
