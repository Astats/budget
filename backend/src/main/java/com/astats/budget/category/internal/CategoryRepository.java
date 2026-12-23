package com.astats.budget.category.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Narrow on purpose: every read names the user (AD6), so there is no inherited {@code findAll()}. */
interface CategoryRepository extends Repository<CategoryEntity, UUID> {

    CategoryEntity save(CategoryEntity category);

    Optional<CategoryEntity> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);

    List<CategoryEntity> findByUserIdAndDeletedAtIsNullOrderBySortOrderAscNameAsc(UUID userId);
}
