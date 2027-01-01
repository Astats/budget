package com.astats.budget.category.internal;

import com.astats.budget.shared.Kind;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Narrow on purpose: every read names the user (AD6), so there is no inherited {@code findAll()}. */
interface CategoryRepository extends Repository<CategoryEntity, UUID> {

    CategoryEntity save(CategoryEntity category);

    void flush();

    Optional<CategoryEntity> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);

    /** Also finds a deleted category. */
    Optional<CategoryEntity> findByIdAndUserId(UUID id, UUID userId);

    @Query("""
            from CategoryEntity c
            where c.userId = :userId and (:includeDeleted = true or c.deletedAt is null)
            order by c.kind, c.sortOrder, c.name, c.id""")
    List<CategoryEntity> list(UUID userId, boolean includeDeleted);

    /** Compares as the unique index does: with the database's {@code lower()}, among active categories. */
    @Query("""
            select count(c) > 0 from CategoryEntity c
            where c.userId = :userId and c.kind = :kind and c.deletedAt is null
              and lower(c.name) = lower(:name) and c.id <> :exceptId""")
    boolean isNameTaken(UUID userId, Kind kind, String name, UUID exceptId);

    /** Compares as {@link #isNameTaken}. */
    @Query("""
            from CategoryEntity c
            where c.userId = :userId and c.kind = :kind and c.deletedAt is null and lower(c.name) = lower(:name)""")
    Optional<CategoryEntity> findActiveByName(UUID userId, Kind kind, String name);

    /**
     * Makes other changes to this user's categories wait until the current transaction ends. The rules
     * concern several rows (unique names, the limit, the order), so locking single rows isn't enough.
     */
    @Query(value = """
                    SELECT 1 FROM pg_advisory_xact_lock(
                        hashtextextended('categories:' || CAST(:userId AS text), 0))""", nativeQuery = true)
    int lockAll(UUID userId);

    /** Waits for {@link #lockAll} and makes it wait, but any number of transactions can hold this one. */
    @Query(value = """
                    SELECT 1 FROM pg_advisory_xact_lock_shared(
                        hashtextextended('categories:' || CAST(:userId AS text), 0))""", nativeQuery = true)
    int lockAllShared(UUID userId);
}
