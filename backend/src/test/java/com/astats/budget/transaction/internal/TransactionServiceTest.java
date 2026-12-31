package com.astats.budget.transaction.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.astats.budget.category.CategoryLookup;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.DomainException;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.idempotency.IdempotencyKeys;
import com.astats.budget.transaction.TransactionSelection;
import com.astats.budget.transaction.internal.TransactionService.Changes;
import com.astats.budget.transaction.internal.TransactionService.NewTransaction;
import com.astats.budget.transaction.internal.TransactionService.Page;
import com.astats.budget.transaction.internal.TransactionService.Sort;
import com.astats.budget.transaction.internal.TransactionService.Transaction;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The rules of BUILD_PLAN §4.2 without a database; TransactionApiIT covers them end to end. */
class TransactionServiceTest {

    private static final Instant BEFORE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-01-31T10:00:00Z");
    private static final LocalDate DATE = LocalDate.of(2026, 1, 30);
    private static final UUID USER = UUID.randomUUID();
    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID SALARY = UUID.randomUUID();
    private static final Changes NO_CHANGES = new Changes(null, null, null, null, null, null);

    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final TransactionSearch search = mock(TransactionSearch.class);
    private final CategoryLookup categories = mock(CategoryLookup.class);
    private final IdempotencyKeys keys = mock(IdempotencyKeys.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final TransactionService service = new TransactionService(
            repository, search, categories, keys, currentUser, UUID::randomUUID, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void signedIn() {
        when(currentUser.requireId()).thenReturn(USER);
        when(repository.save(any())).thenAnswer(call -> saved(call.getArgument(0)));
        when(categories.kindOf(any())).thenReturn(Optional.empty());
        when(categories.kindOf(FOOD)).thenReturn(Optional.of(Kind.EXPENSE));
        when(categories.kindOf(SALARY)).thenReturn(Optional.of(Kind.INCOME));
    }

    @Test
    @DisplayName("holds the categories before it checks one, and checks before it saves")
    void createsInOrder() {
        Transaction created = service.create(lunch("EUR", FOOD, DATE), null);

        assertThat(created).isEqualTo(new Transaction(created.id(), Kind.EXPENSE, 1250, "EUR", FOOD, DATE, "Lunch", 0));
        var order = inOrder(categories, repository);
        order.verify(categories).holdCategories();
        order.verify(categories).kindOf(FOOD);
        order.verify(repository).save(any());
        verifyNoInteractions(keys);
    }

    @Test
    @DisplayName("looks for a page only if it can have transactions")
    void listsPages() {
        TransactionSelection filter = new TransactionSelection(null, List.of(), null, null, "");
        Transaction last = new Transaction(UUID.randomUUID(), Kind.EXPENSE, 1250, "EUR", FOOD, DATE, "Lunch", 0);
        when(search.count(USER, filter)).thenReturn(101L);
        when(search.find(USER, filter, Sort.DATE_DESC, 50, 100)).thenReturn(List.of(last));

        assertThat(service.list(filter, Sort.DATE_DESC, 2, 50)).isEqualTo(new Page(List.of(last), 101));
        assertThat(service.list(filter, Sort.DATE_DESC, Integer.MAX_VALUE, 500)).isEqualTo(new Page(List.of(), 101));
        verify(search, times(1)).find(any(), any(), any(), anyInt(), anyLong());
    }

    @Test
    @DisplayName("refuses date ranges before it searches")
    void invalidRanges() {
        assertProblem(() -> list(DATE, DATE.minusDays(1)), "date-range-reversed");
        assertProblem(() -> list(DATE, DATE.plusYears(10)), "date-range-too-long");
        assertProblem(() -> list(LocalDate.MAX, null), "date-out-of-range");
        assertProblem(() -> list(null, LocalDate.of(0, 12, 31)), "date-out-of-range");
        verifyNoInteractions(search);
    }

    private void list(LocalDate from, LocalDate to) {
        service.list(new TransactionSelection(null, List.of(), from, to, ""), Sort.DATE_DESC, 0, 50);
    }

    @Test
    @DisplayName("refuses unknown currencies and categories, categories of the other kind and odd years")
    void invalidRequests() {
        assertProblem(() -> service.create(lunch("ZZZ", FOOD, DATE), null), "unknown-currency");
        assertProblem(() -> service.create(lunch("XAU", FOOD, DATE), null), "unknown-currency");
        assertProblem(() -> service.create(lunch("EUR", UUID.randomUUID(), DATE), null), "category-not-found");
        assertProblem(() -> service.create(lunch("EUR", SALARY, DATE), null), "category-kind-mismatch");
        assertProblem(() -> service.create(lunch("EUR", FOOD, LocalDate.of(0, 12, 31)), null), "date-out-of-range");
        assertProblem(() -> service.create(lunch("EUR", FOOD, LocalDate.of(10_000, 1, 1)), null), "date-out-of-range");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("accepts the first and the last date")
    void dateBounds() {
        for (LocalDate date : new LocalDate[] {LocalDate.of(1, 1, 1), LocalDate.of(9999, 12, 31)}) {
            assertThat(service.create(lunch("EUR", FOOD, date), null).date()).isEqualTo(date);
        }
    }

    @Test
    @DisplayName("a user with 1,000,000 transactions can neither create nor restore one")
    void limit() {
        when(repository.hasMoreThan(eq(999_999), eq(USER))).thenReturn(true);
        TransactionEntity deleted = stored(FOOD);
        deleted.delete(BEFORE);

        assertProblem(() -> service.create(lunch("EUR", FOOD, DATE), null), "too-many-transactions");
        assertProblem(() -> service.restore(deleted.id()), "too-many-transactions");

        assertThat(deleted.deletedAt()).isEqualTo(BEFORE);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("an empty patch keeps every value")
    void emptyPatch() {
        TransactionEntity entity = stored(FOOD);

        Transaction updated = service.update(entity.id(), NO_CHANGES, 0);

        assertThat(updated).isEqualTo(new Transaction(entity.id(), Kind.EXPENSE, 1250, "EUR", FOOD, DATE, "Lunch", 0));
        assertThat(entity.updatedAt()).isEqualTo(NOW);
        assertThat(entity.createdAt()).isEqualTo(BEFORE);
    }

    @Test
    @DisplayName("a patch replaces what it contains")
    void fullPatch() {
        TransactionEntity entity = stored(FOOD);
        LocalDate newDate = LocalDate.of(2025, 12, 1);

        Transaction updated =
                service.update(entity.id(), new Changes(Kind.INCOME, AmountMinor.of(7), "JPY", SALARY, newDate, ""), 0);

        assertThat(updated).isEqualTo(new Transaction(entity.id(), Kind.INCOME, 7, "JPY", SALARY, newDate, "", 0));
    }

    @Test
    @DisplayName("a patch may not break a rule, not even with one half of kind and category")
    void invalidPatches() {
        TransactionEntity entity = stored(FOOD);

        assertProblem(
                () -> patch(entity, new Changes(Kind.INCOME, null, null, null, null, null)), "category-kind-mismatch");
        assertProblem(() -> patch(entity, new Changes(null, null, null, SALARY, null, null)), "category-kind-mismatch");
        assertProblem(
                () -> patch(entity, new Changes(null, null, null, UUID.randomUUID(), null, null)),
                "category-not-found");
        assertProblem(() -> patch(entity, new Changes(null, null, "ZZZ", null, null, null)), "unknown-currency");
        assertProblem(
                () -> patch(entity, new Changes(null, null, null, null, LocalDate.MAX, null)), "date-out-of-range");

        assertThat(entity.updatedAt()).isEqualTo(BEFORE);
    }

    @Test
    @DisplayName("a stale version stops changing and deleting")
    void staleVersion() {
        TransactionEntity entity = stored(FOOD);

        assertProblem(() -> service.update(entity.id(), NO_CHANGES, 1), "precondition-failed");
        assertProblem(() -> service.delete(entity.id(), 1), "precondition-failed");

        assertThat(entity.updatedAt()).isEqualTo(BEFORE);
        service.delete(entity.id(), 0);
        assertThat(entity.deletedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("restoring needs the category, holds it first, and is a no-op for an active transaction")
    void restore() {
        TransactionEntity entity = stored(FOOD);
        service.restore(entity.id());
        assertThat(entity.updatedAt()).isEqualTo(BEFORE);

        entity.delete(BEFORE);
        when(categories.kindOf(FOOD)).thenReturn(Optional.empty());
        assertProblem(() -> service.restore(entity.id()), "category-deleted");
        assertThat(entity.deletedAt()).isEqualTo(BEFORE);

        when(categories.kindOf(FOOD)).thenReturn(Optional.of(Kind.EXPENSE));
        service.restore(entity.id());
        assertThat(entity.deletedAt()).isNull();
        assertThat(entity.updatedAt()).isEqualTo(NOW);

        var order = inOrder(categories, repository);
        order.verify(categories).holdCategories();
        order.verify(repository).findForRestore(entity.id(), USER);
    }

    @Test
    @DisplayName("an unknown id is not found")
    void unknownId() {
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(any(), any())).thenReturn(Optional.empty());
        when(repository.findForRestore(any(), any())).thenReturn(Optional.empty());
        UUID id = UUID.randomUUID();

        assertProblem(() -> service.get(id), "not-found");
        assertProblem(() -> service.update(id, NO_CHANGES, 0), "not-found");
        assertProblem(() -> service.delete(id, 0), "not-found");
        assertProblem(() -> service.restore(id), "not-found");
        verify(repository, never()).hasMoreThan(anyInt(), any());
    }

    private Transaction patch(TransactionEntity entity, Changes changes) {
        return service.update(entity.id(), changes, 0);
    }

    private static NewTransaction lunch(String currency, UUID category, LocalDate date) {
        return new NewTransaction(Kind.EXPENSE, AmountMinor.of(1250), currency, category, date, "Lunch");
    }

    private TransactionEntity stored(UUID category) {
        TransactionEntity entity = saved(new TransactionEntity(
                UUID.randomUUID(),
                Kind.EXPENSE,
                AmountMinor.of(1250),
                CurrencyCode.of("EUR"),
                category,
                DATE,
                "Lunch",
                BEFORE));
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(entity.id(), USER)).thenReturn(Optional.of(entity));
        when(repository.findForRestore(entity.id(), USER)).thenReturn(Optional.of(entity));
        return entity;
    }

    /** Hibernate sets the version when it saves. */
    private static TransactionEntity saved(TransactionEntity entity) {
        ReflectionTestUtils.setField(entity, "version", 0L);
        return entity;
    }

    private static void assertProblem(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        DomainException.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
