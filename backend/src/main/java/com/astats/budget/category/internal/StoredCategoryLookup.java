package com.astats.budget.category.internal;

import com.astats.budget.category.CategoryLookup;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.Kind;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class StoredCategoryLookup implements CategoryLookup {

    private final CategoryRepository categories;
    private final CurrentUser currentUser;

    StoredCategoryLookup(CategoryRepository categories, CurrentUser currentUser) {
        this.categories = categories;
        this.currentUser = currentUser;
    }

    @Override
    public void holdCategories() {
        categories.lockAllShared(currentUser.requireId());
    }

    @Override
    public Optional<Kind> kindOf(UUID categoryId) {
        return categories
                .findByIdAndUserIdAndDeletedAtIsNull(categoryId, currentUser.requireId())
                .map(CategoryEntity::kind);
    }
}
