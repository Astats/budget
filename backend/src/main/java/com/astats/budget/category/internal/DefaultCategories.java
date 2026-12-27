package com.astats.budget.category.internal;

import com.astats.budget.account.UserRegistered;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Gives a new user the default categories (BUILD_PLAN §4.2; colours and icons as in IWA-2). */
@Component
class DefaultCategories {

    private record Seed(String name, String color, CategoryIcon icon) {}

    private static final List<Seed> EXPENSE = List.of(
            new Seed("Housing", "#0f766e", CategoryIcon.HOME),
            new Seed("Food", "#ea580c", CategoryIcon.UTENSILS),
            new Seed("Transport", "#2563eb", CategoryIcon.CAR),
            new Seed("Utilities", "#ca8a04", CategoryIcon.PLUG),
            new Seed("Health", "#dc2626", CategoryIcon.HEART_PULSE),
            new Seed("Entertainment", "#9333ea", CategoryIcon.FILM),
            new Seed("Shopping", "#db2777", CategoryIcon.SHOPPING_BAG),
            new Seed("Other", "#64748b", CategoryIcon.CIRCLE_ELLIPSIS));

    private static final List<Seed> INCOME = List.of(
            new Seed("Salary", "#16a34a", CategoryIcon.BRIEFCASE),
            new Seed("Freelance", "#0891b2", CategoryIcon.LAPTOP),
            new Seed("Gifts", "#c026d3", CategoryIcon.GIFT),
            new Seed("Interest", "#65a30d", CategoryIcon.PIGGY_BANK),
            new Seed("Other", "#64748b", CategoryIcon.CIRCLE_ELLIPSIS));

    private final CategoryRepository categories;
    private final IdGenerator ids;

    DefaultCategories(CategoryRepository categories, IdGenerator ids) {
        this.categories = categories;
        this.ids = ids;
    }

    /** Runs in the publisher's transaction, as the new user: both succeed or neither does. */
    @EventListener
    void onUserRegistered(UserRegistered event) {
        save(Kind.EXPENSE, EXPENSE, event);
        save(Kind.INCOME, INCOME, event);
    }

    private void save(Kind kind, List<Seed> seeds, UserRegistered event) {
        for (int i = 0; i < seeds.size(); i++) {
            Seed seed = seeds.get(i);
            categories.save(new CategoryEntity(
                    ids.newId(), kind, seed.name(), seed.color(), seed.icon().key(), i, event.at()));
        }
    }
}
