package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import com.astats.budget.transfer.internal.ImportJob.NewCategory;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NewCategoriesTest {

    private final NewCategories categories = new NewCategories();

    @Test
    @DisplayName("one entry per category; those that only duplicates have come last")
    void list() {
        categories.add("pets", row("Pets"), true);
        categories.add("books", row("Books"), true);
        categories.add("books", row("BOOKS"), false);
        categories.add("books", row("books"), true);
        categories.add("toys", row("Toys"), false);

        assertThat(categories.list())
                .containsExactly(
                        new NewCategory(Kind.EXPENSE, "Books", false),
                        new NewCategory(Kind.EXPENSE, "Toys", false),
                        new NewCategory(Kind.EXPENSE, "Pets", true));
    }

    @Test
    @DisplayName("not more than a user can have")
    void limit() {
        for (int i = 0; i < 201; i++) {
            categories.add("c" + i, row("C" + i), false);
        }
        assertThat(categories.list()).hasSize(200);
    }

    private static FileRow.Valid row(String category) {
        return new FileRow.Valid(
                2,
                null,
                Kind.EXPENSE,
                AmountMinor.of(1),
                CurrencyCode.of("EUR"),
                category,
                LocalDate.of(2026, 3, 1),
                "");
    }
}
