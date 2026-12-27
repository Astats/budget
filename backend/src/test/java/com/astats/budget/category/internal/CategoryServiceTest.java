package com.astats.budget.category.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.astats.budget.category.CategoryUsage;
import com.astats.budget.category.internal.CategoryService.Changes;
import com.astats.budget.category.internal.CategoryService.NewCategory;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.DomainException;
import com.astats.budget.shared.Kind;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The rules of BUILD_PLAN §4.2 without a database; CategoryApiIT covers them end to end. */
class CategoryServiceTest {

    private static final Instant BEFORE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-01-31T10:00:00Z");
    private static final UUID USER = UUID.randomUUID();

    private final CategoryRepository repository = mock(CategoryRepository.class);
    private final CategoryUsage usage = mock(CategoryUsage.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final CategoryService service =
            new CategoryService(repository, usage, currentUser, UUID::randomUUID, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void signedIn() {
        when(currentUser.requireId()).thenReturn(USER);
        when(repository.save(any())).thenAnswer(call -> saved(call.getArgument(0)));
    }

    @Test
    @DisplayName("a new category goes after the last one of its kind, whatever gaps there are")
    void createsAtTheEnd() {
        stored(category(Kind.EXPENSE, 4), category(Kind.EXPENSE, 1), category(Kind.INCOME, 9));

        assertThat(service.create(pets(Kind.EXPENSE)).sortOrder()).isEqualTo(5);
        assertThat(service.create(pets(Kind.INCOME)).sortOrder()).isEqualTo(10);
    }

    @Test
    @DisplayName("the first category of a kind gets position 0")
    void createsTheFirst() {
        stored();

        assertThat(service.create(pets(Kind.EXPENSE)).sortOrder()).isZero();
    }

    @Test
    @DisplayName("takes the lock before it checks anything")
    void locksFirst() {
        stored();

        service.create(pets(Kind.EXPENSE));

        var order = inOrder(repository);
        order.verify(repository).lockAll(USER);
        order.verify(repository).isNameTaken(eq(USER), eq(Kind.EXPENSE), eq("Pets"), any());
        order.verify(repository).save(any());
    }

    @Test
    @DisplayName("creates the 200th category but not the 201st, counting both kinds")
    void limit() {
        stored(many(199));
        service.create(pets(Kind.EXPENSE));

        stored(many(200));
        assertProblem(() -> service.create(pets(Kind.EXPENSE)), "too-many-categories");
    }

    @Test
    @DisplayName("a taken name stops creating, renaming and restoring")
    void nameTaken() {
        CategoryEntity food = category(Kind.EXPENSE, 0);
        stored(food);
        when(repository.isNameTaken(any(), any(), any(), any())).thenReturn(true);

        assertProblem(() -> service.create(pets(Kind.EXPENSE)), "category-name-taken");
        assertProblem(() -> service.update(food.id(), new Changes("Pets", null, null), 0), "category-name-taken");
        food.delete(BEFORE);
        assertProblem(() -> service.restore(food.id()), "category-name-taken");

        assertThat(food.name()).isEqualTo("Food");
        assertThat(food.deletedAt()).isEqualTo(BEFORE);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("an update keeps what it doesn't mention and sets updatedAt")
    void partialUpdate() {
        CategoryEntity food = category(Kind.EXPENSE, 3);
        stored(food);

        service.update(food.id(), new Changes(null, "#000000", null), 0);

        assertThat(food)
                .extracting(CategoryEntity::name, CategoryEntity::color, CategoryEntity::icon)
                .containsExactly("Food", "#000000", "tag");
        assertThat(food.sortOrder()).isEqualTo(3);
        assertThat(food.updatedAt()).isEqualTo(NOW);

        service.update(food.id(), new Changes(null, null, CategoryIcon.HEART_PULSE), 0);
        assertThat(food.icon()).isEqualTo("heart-pulse");
    }

    @Test
    @DisplayName("a stale version changes nothing")
    void staleVersion() {
        CategoryEntity food = category(Kind.EXPENSE, 0);
        stored(food);

        assertProblem(() -> service.update(food.id(), new Changes("Pets", null, null), 1), "precondition-failed");
        assertProblem(() -> service.delete(food.id(), 1), "precondition-failed");

        assertThat(food.updatedAt()).isEqualTo(BEFORE);
        assertThat(food.deletedAt()).isNull();
    }

    @Test
    @DisplayName("deletes an unused category only")
    void deletes() {
        CategoryEntity food = category(Kind.EXPENSE, 0);
        stored(food);
        when(usage.isInUse(food.id())).thenReturn(true);
        assertProblem(() -> service.delete(food.id(), 0), "category-in-use");
        assertThat(food.deletedAt()).isNull();

        when(usage.isInUse(food.id())).thenReturn(false);
        service.delete(food.id(), 0);
        assertThat(food.deletedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("restoring respects the limit, except for a category that isn't deleted")
    void restores() {
        CategoryEntity food = category(Kind.EXPENSE, 0);
        stored(many(200));
        when(repository.findByIdAndUserId(food.id(), USER)).thenReturn(Optional.of(food));

        assertThat(service.restore(food.id()).deletedAt()).isNull();
        assertThat(food.updatedAt()).isEqualTo(BEFORE);

        food.delete(BEFORE);
        assertProblem(() -> service.restore(food.id()), "too-many-categories");
        stored(many(199));
        assertThat(service.restore(food.id()).deletedAt()).isNull();
        assertThat(food.updatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("moves transactions only between two categories of the same kind")
    void reassigns() {
        CategoryEntity food = category(Kind.EXPENSE, 0);
        CategoryEntity housing = category(Kind.EXPENSE, 1);
        CategoryEntity salary = category(Kind.INCOME, 0);
        stored(food, housing, salary);
        when(usage.moveTransactions(food.id(), housing.id())).thenReturn(7);

        assertThat(service.reassign(food.id(), housing.id())).isEqualTo(7);
        assertProblem(() -> service.reassign(food.id(), salary.id()), "category-kind-mismatch");
        assertProblem(() -> service.reassign(food.id(), food.id()), "same-category");
        assertProblem(() -> service.reassign(food.id(), UUID.randomUUID()), "not-found");
    }

    @Test
    @DisplayName("reordering touches only categories whose position changes")
    void reorders() {
        CategoryEntity first = category(Kind.EXPENSE, 0);
        CategoryEntity second = category(Kind.EXPENSE, 1);
        CategoryEntity third = category(Kind.EXPENSE, 2);
        stored(first, second, third, category(Kind.INCOME, 0));

        service.reorder(Kind.EXPENSE, List.of(first.id(), third.id(), second.id()));

        assertThat(List.of(first, second, third))
                .extracting(CategoryEntity::sortOrder)
                .containsExactly(0, 2, 1);
        assertThat(first.updatedAt()).isEqualTo(BEFORE);
        assertThat(second.updatedAt()).isEqualTo(NOW);
        assertProblem(
                () -> service.reorder(Kind.EXPENSE, List.of(first.id(), first.id(), second.id())),
                "category-order-mismatch");
    }

    @Test
    @DisplayName("the contract offers exactly the icons the app knows")
    void iconsMatchTheContract() {
        assertThat(com.astats.api.model.CategoryIcon.values())
                .extracting(com.astats.api.model.CategoryIcon::getValue)
                .containsExactly(java.util.Arrays.stream(CategoryIcon.values())
                        .map(CategoryIcon::key)
                        .toArray(String[]::new));
        assertThatThrownBy(() -> CategoryIcon.fromKey("skull")).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertProblem(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        DomainException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private void stored(CategoryEntity... categories) {
        when(repository.list(USER, false)).thenReturn(List.of(categories));
        for (CategoryEntity category : categories) {
            when(repository.findByIdAndUserIdAndDeletedAtIsNull(category.id(), USER))
                    .thenReturn(Optional.of(category));
            when(repository.findByIdAndUserId(category.id(), USER)).thenReturn(Optional.of(category));
        }
    }

    private static CategoryEntity[] many(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> category(i % 2 == 0 ? Kind.INCOME : Kind.EXPENSE, i))
                .toArray(CategoryEntity[]::new);
    }

    private static NewCategory pets(Kind kind) {
        return new NewCategory(kind, "Pets", "#112233", CategoryIcon.PAW_PRINT);
    }

    private static CategoryEntity category(Kind kind, int sortOrder) {
        return saved(new CategoryEntity(UUID.randomUUID(), kind, "Food", "#112233", "tag", sortOrder, BEFORE));
    }

    /** Hibernate sets the version when it inserts the row. */
    private static CategoryEntity saved(CategoryEntity category) {
        ReflectionTestUtils.setField(category, "version", 0L);
        return category;
    }
}
