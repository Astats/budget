package com.astats.budget.transaction.internal;

import com.astats.budget.category.CategoryLookup;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.PreconditionFailedException;
import com.astats.budget.shared.UnprocessableEntityException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The signed-in user's transactions (BUILD_PLAN §4.2). One of another user is "not found". */
@Service
public class TransactionService {

    /**
     * Protects the database, so it needn't be exact: simultaneous requests can exceed it by a few,
     * which costs less than letting them wait for each other.
     */
    static final int MAX_TRANSACTIONS = 1_000_000;

    public record Transaction(
            UUID id,
            Kind kind,
            long amountMinor,
            String currency,
            UUID categoryId,
            LocalDate date,
            String note,
            long version) {}

    /** The currency is any three letters; the service checks that it exists. */
    public record NewTransaction(
            Kind kind, AmountMinor amount, String currency, UUID categoryId, LocalDate date, String note) {}

    /** What to change; null leaves a value as it is. An empty note removes the note. */
    public record Changes(
            @Nullable Kind kind,
            @Nullable AmountMinor amount,
            @Nullable String currency,
            @Nullable UUID categoryId,
            @Nullable LocalDate date,
            @Nullable String note) {}

    private final TransactionRepository transactions;
    private final CategoryLookup categories;
    private final IdempotencyKeys idempotencyKeys;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;

    TransactionService(
            TransactionRepository transactions,
            CategoryLookup categories,
            IdempotencyKeys idempotencyKeys,
            CurrentUser currentUser,
            IdGenerator ids,
            Clock clock) {
        this.transactions = transactions;
        this.categories = categories;
        this.idempotencyKeys = idempotencyKeys;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Transaction get(UUID id) {
        return toTransaction(find(id));
    }

    /** With a key, repeating the request returns the first result instead of creating another one. */
    @Transactional
    public Transaction create(NewTransaction request, @Nullable UUID idempotencyKey) {
        if (idempotencyKey == null) {
            return create(request);
        }
        return idempotencyKeys.once(
                idempotencyKey, "createTransaction", request, Transaction.class, () -> create(request));
    }

    private Transaction create(NewTransaction request) {
        CurrencyCode currency = requireCurrency(request.currency());
        requireInRange(request.date());
        categories.holdCategories();
        requireCategory(request.categoryId(), request.kind());
        requireRoom();
        return flushed(transactions.save(new TransactionEntity(
                ids.newId(),
                request.kind(),
                request.amount(),
                currency,
                request.categoryId(),
                request.date(),
                request.note(),
                clock.instant())));
    }

    @Transactional
    public Transaction update(UUID id, Changes changes, long expectedVersion) {
        categories.holdCategories();
        TransactionEntity transaction = find(id, expectedVersion);
        String currency = changes.currency();
        Kind kind = Objects.requireNonNullElse(changes.kind(), transaction.kind());
        UUID categoryId = Objects.requireNonNullElse(changes.categoryId(), transaction.categoryId());
        LocalDate date = Objects.requireNonNullElse(changes.date(), transaction.date());
        requireInRange(date);
        requireCategory(categoryId, kind);
        transaction.change(
                kind,
                Objects.requireNonNullElse(changes.amount(), transaction.amount()),
                currency == null ? transaction.currency() : requireCurrency(currency),
                categoryId,
                date,
                Objects.requireNonNullElse(changes.note(), transaction.note()),
                clock.instant());
        return flushed(transaction);
    }

    @Transactional
    public void delete(UUID id, long expectedVersion) {
        find(id, expectedVersion).delete(clock.instant());
    }

    /** Undoes {@link #delete}; does nothing if the transaction isn't deleted. */
    @Transactional
    public Transaction restore(UUID id) {
        categories.holdCategories();
        TransactionEntity transaction =
                transactions.findForRestore(id, currentUser.requireId()).orElseThrow(NotFoundException::new);
        if (transaction.deletedAt() == null) {
            return toTransaction(transaction);
        }
        // A category can be deleted once all its transactions are.
        if (categories.kindOf(transaction.categoryId()).isEmpty()) {
            throw new ConflictException("category-deleted");
        }
        requireRoom();
        transaction.restore(clock.instant());
        return flushed(transaction);
    }

    private TransactionEntity find(UUID id) {
        return transactions
                .findByIdAndUserIdAndDeletedAtIsNull(id, currentUser.requireId())
                .orElseThrow(NotFoundException::new);
    }

    private TransactionEntity find(UUID id, long expectedVersion) {
        TransactionEntity transaction = find(id);
        if (versionOf(transaction) != expectedVersion) {
            throw new PreconditionFailedException();
        }
        return transaction;
    }

    private void requireCategory(UUID categoryId, Kind kind) {
        Kind actual = categories.kindOf(categoryId).orElseThrow(() -> new NotFoundException("category-not-found"));
        if (actual != kind) {
            throw new UnprocessableEntityException("category-kind-mismatch");
        }
    }

    private void requireRoom() {
        if (transactions.hasMoreThan(MAX_TRANSACTIONS - 1, currentUser.requireId())) {
            throw new UnprocessableEntityException("too-many-transactions");
        }
    }

    private static CurrencyCode requireCurrency(String code) {
        if (!CurrencyCode.isValid(code)) {
            throw new UnprocessableEntityException("unknown-currency");
        }
        return CurrencyCode.of(code);
    }

    /** Java also reads years such as -0001 and +12026, which aren't {@code YYYY} (BUILD_PLAN §4.2). */
    private static void requireInRange(LocalDate date) {
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new UnprocessableEntityException("date-out-of-range");
        }
    }

    /** Writes the change, which increments the version we return. */
    private Transaction flushed(TransactionEntity transaction) {
        transactions.flush();
        return toTransaction(transaction);
    }

    private static Transaction toTransaction(TransactionEntity entity) {
        return new Transaction(
                entity.id(),
                entity.kind(),
                entity.amount().value(),
                entity.currency().code(),
                entity.categoryId(),
                entity.date(),
                entity.note(),
                versionOf(entity));
    }

    private static long versionOf(TransactionEntity entity) {
        return Objects.requireNonNull(entity.version(), "version of a saved transaction");
    }
}
