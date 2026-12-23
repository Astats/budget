package com.astats.budget.category.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The application-side guard: Hibernate stamps and filters by the current user (AD6). */
@DatabaseTest
class CategoryRepositoryIT {

    private static final Instant NOW = Instant.parse("2026-01-31T10:00:00Z");

    @Autowired
    CategoryRepository categories;

    @Autowired
    EntityManager entityManager;

    @Autowired
    TestUsers users;

    @Autowired
    IdGenerator ids;

    UUID alice;
    UUID bob;

    @BeforeEach
    void twoUsers() {
        alice = users.create();
        bob = users.create();
    }

    @Test
    @DisplayName("a saved category belongs to the current user and reads back unchanged")
    void savesForTheCurrentUser() {
        UUID id = save(alice, "Food", 2);

        CategoryEntity food = users.as(
                alice,
                () -> categories.findByIdAndUserIdAndDeletedAtIsNull(id, alice).orElseThrow());

        assertThat(food.id()).isEqualTo(id);
        assertThat(food.userId()).isEqualTo(alice);
        assertThat(food.kind()).isEqualTo(Kind.EXPENSE);
        assertThat(food.name()).isEqualTo("Food");
        assertThat(food.color()).isEqualTo("#112233");
        assertThat(food.icon()).isEqualTo("tag");
        assertThat(food.sortOrder()).isEqualTo(2);
        assertThat(food.version()).isZero();
        assertThat(food.createdAt()).isEqualTo(NOW);
        assertThat(food.updatedAt()).isEqualTo(NOW);
        assertThat(food.deletedAt()).isNull();
    }

    @Test
    @DisplayName("Hibernate hides another user's category, even when loading by primary key")
    void otherUsersCategoriesAreInvisible() {
        UUID id = save(alice, "Food", 0);

        // Even code that passes the wrong user id gets nothing.
        assertThat(users.as(bob, () -> categories.findByIdAndUserIdAndDeletedAtIsNull(id, alice)))
                .isEmpty();
        assertThat(users.as(bob, () -> entityManager.find(CategoryEntity.class, id)))
                .isNull();
        assertThat(users.anonymously(() -> entityManager.find(CategoryEntity.class, id)))
                .isNull();
        assertThat(users.as(alice, () -> entityManager.find(CategoryEntity.class, id)))
                .isNotNull();
    }

    @Test
    @DisplayName("Hibernate adds the user to the SQL itself, independently of row-level security")
    void tenantFilterIsInTheQuery() {
        save(alice, "Food", 0);

        List<?> seen = users.as(alice, () -> {
            // Pretend row-level security let Bob's rows through: switch only the database's user.
            entityManager
                    .createNativeQuery("SELECT set_config('app.user_id', :bob, true)", String.class)
                    .setParameter("bob", bob.toString())
                    .getSingleResult();
            insertAs(bob);
            return entityManager
                    .createQuery("from CategoryEntity", CategoryEntity.class)
                    .getResultList();
        });

        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("nobody signed in: nothing can be saved")
    void anonymousSaveFails() {
        assertThatThrownBy(() -> users.anonymously(() -> {
                    categories.save(category(ids.newId(), "Food", 0));
                    entityManager.flush();
                    return true;
                }))
                .hasStackTraceContaining("violates row-level security policy");
    }

    @Test
    @DisplayName("the version increases with each change")
    void versionIncrements() {
        UUID id = save(alice, "Food", 0);

        users.as(alice, () -> {
            categories
                    .findByIdAndUserIdAndDeletedAtIsNull(id, alice)
                    .orElseThrow()
                    .rename("Groceries", NOW);
            return true;
        });

        CategoryEntity renamed = users.as(
                alice,
                () -> categories.findByIdAndUserIdAndDeletedAtIsNull(id, alice).orElseThrow());
        assertThat(renamed.version()).isEqualTo(1);
        assertThat(renamed.name()).isEqualTo("Groceries");
    }

    @Test
    @DisplayName("a deleted category is no longer found or listed")
    void softDelete() {
        UUID id = save(alice, "Food", 0);

        users.as(alice, () -> {
            categories
                    .findByIdAndUserIdAndDeletedAtIsNull(id, alice)
                    .orElseThrow()
                    .delete(NOW);
            return true;
        });

        assertThat(users.as(alice, () -> categories.findByIdAndUserIdAndDeletedAtIsNull(id, alice)))
                .isEmpty();
        assertThat(users.as(alice, () -> categories.findByUserIdAndDeletedAtIsNullOrderBySortOrderAscNameAsc(alice)))
                .isEmpty();
        assertThat(users.as(
                        alice,
                        () -> entityManager.find(CategoryEntity.class, id).deletedAt()))
                .isEqualTo(NOW);
    }

    @Test
    @DisplayName("lists the user's categories by sort order, then name")
    void listsInOrder() {
        save(alice, "Transport", 1);
        save(alice, "Housing", 0);
        save(alice, "Food", 1);
        save(bob, "Other", 0);

        assertThat(users.as(alice, () -> categories.findByUserIdAndDeletedAtIsNullOrderBySortOrderAscNameAsc(alice)))
                .extracting(CategoryEntity::name)
                .containsExactly("Housing", "Food", "Transport");
    }

    private UUID save(UUID user, String name, int sortOrder) {
        UUID id = ids.newId();
        users.as(user, () -> categories.save(category(id, name, sortOrder)));
        return id;
    }

    private static CategoryEntity category(UUID id, String name, int sortOrder) {
        return new CategoryEntity(id, Kind.EXPENSE, name, "#112233", "tag", sortOrder, NOW);
    }

    private void insertAs(UUID user) {
        entityManager
                .createNativeQuery("""
                        INSERT INTO categories (id, user_id, name, kind, color, icon)
                        VALUES (:id, :user, 'Visible to the database', 'expense', '#112233', 'tag')""")
                .setParameter("id", ids.newId())
                .setParameter("user", user)
                .executeUpdate();
    }
}
