package com.astats.budget.category.internal;

import com.astats.budget.category.CategoryUsage;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.PreconditionFailedException;
import com.astats.budget.shared.UnprocessableEntityException;
import io.micrometer.observation.annotation.Observed;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The signed-in user's categories (BUILD_PLAN §4.2). A category of another user is "not found". */
@Service
@Observed
public class CategoryService {

    static final int MAX_CATEGORIES = 200;

    public record Category(
            UUID id,
            Kind kind,
            String name,
            String color,
            String icon,
            int sortOrder,
            @Nullable Instant deletedAt,
            long version) {}

    public record NewCategory(Kind kind, String name, String color, CategoryIcon icon) {}

    /** What to change; null leaves a value as it is. */
    public record Changes(
            @Nullable String name,
            @Nullable String color,
            @Nullable CategoryIcon icon) {}

    private final CategoryRepository categories;
    private final CategoryUsage usage;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;

    CategoryService(
            CategoryRepository categories, CategoryUsage usage, CurrentUser currentUser, IdGenerator ids, Clock clock) {
        this.categories = categories;
        this.usage = usage;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
    }

    /** Ordered by kind, then in the user's order. */
    @Transactional(readOnly = true)
    public List<Category> list(boolean includeDeleted) {
        return categories.list(currentUser.requireId(), includeDeleted).stream()
                .map(CategoryService::toCategory)
                .toList();
    }

    @Transactional(readOnly = true)
    public Category get(UUID id) {
        return toCategory(find(id, currentUser.requireId()));
    }

    @Transactional
    public Category create(NewCategory request) {
        UUID userId = lock();
        UUID id = ids.newId();
        requireNameFree(userId, request.kind(), request.name(), id);
        List<CategoryEntity> existing = categories.list(userId, false);
        requireRoom(existing);
        int last = existing.stream()
                .filter(category -> category.kind() == request.kind())
                .mapToInt(CategoryEntity::sortOrder)
                .max()
                .orElse(-1);
        CategoryEntity created = categories.save(new CategoryEntity(
                id,
                request.kind(),
                request.name(),
                request.color(),
                request.icon().key(),
                last + 1,
                clock.instant()));
        return flushed(created);
    }

    @Transactional
    public Category update(UUID id, Changes changes, long expectedVersion) {
        UUID userId = lock();
        CategoryEntity category = find(id, userId, expectedVersion);
        String name = Objects.requireNonNullElse(changes.name(), category.name());
        CategoryIcon icon = changes.icon();
        requireNameFree(userId, category.kind(), name, id);
        category.change(
                name,
                Objects.requireNonNullElse(changes.color(), category.color()),
                icon == null ? category.icon() : icon.key(),
                clock.instant());
        return flushed(category);
    }

    @Transactional
    public void delete(UUID id, long expectedVersion) {
        CategoryEntity category = find(id, lock(), expectedVersion);
        if (usage.isInUse(id)) {
            throw new ConflictException("category-in-use");
        }
        category.delete(clock.instant());
    }

    /** Undoes {@link #delete}; does nothing if the category isn't deleted. */
    @Transactional
    public Category restore(UUID id) {
        UUID userId = lock();
        CategoryEntity category = categories.findByIdAndUserId(id, userId).orElseThrow(NotFoundException::new);
        if (category.deletedAt() == null) {
            return toCategory(category);
        }
        requireNameFree(userId, category.kind(), category.name(), id);
        requireRoom(categories.list(userId, false));
        category.restore(clock.instant());
        return flushed(category);
    }

    /** Moves the transactions of a category; returns how many, not counting deleted ones. */
    @Transactional
    public int reassign(UUID id, UUID targetId) {
        UUID userId = lock();
        CategoryEntity source = find(id, userId);
        CategoryEntity target = find(targetId, userId);
        if (source.id().equals(target.id())) {
            throw new UnprocessableEntityException("same-category");
        }
        if (source.kind() != target.kind()) {
            throw new UnprocessableEntityException("category-kind-mismatch");
        }
        return usage.moveTransactions(id, targetId);
    }

    /** Sets the order of a kind; {@code orderedIds} must name each of its categories once. */
    @Transactional
    public void reorder(Kind kind, List<UUID> orderedIds) {
        Map<UUID, CategoryEntity> existing = categories.list(lock(), false).stream()
                .filter(category -> category.kind() == kind)
                .collect(Collectors.toMap(CategoryEntity::id, Function.identity()));
        // The size differs if an id occurs twice.
        if (orderedIds.size() != existing.size() || !new HashSet<>(orderedIds).equals(existing.keySet())) {
            throw new UnprocessableEntityException("category-order-mismatch");
        }
        Instant now = clock.instant();
        for (int position = 0; position < orderedIds.size(); position++) {
            Objects.requireNonNull(existing.get(orderedIds.get(position))).moveTo(position, now);
        }
    }

    /** Every change starts here, so the checks below still hold when it commits. */
    private UUID lock() {
        UUID userId = currentUser.requireId();
        categories.lockAll(userId);
        return userId;
    }

    private CategoryEntity find(UUID id, UUID userId) {
        return categories.findByIdAndUserIdAndDeletedAtIsNull(id, userId).orElseThrow(NotFoundException::new);
    }

    private CategoryEntity find(UUID id, UUID userId, long expectedVersion) {
        CategoryEntity category = find(id, userId);
        if (versionOf(category) != expectedVersion) {
            throw new PreconditionFailedException();
        }
        return category;
    }

    private void requireNameFree(UUID userId, Kind kind, String name, UUID exceptId) {
        if (categories.isNameTaken(userId, kind, name, exceptId)) {
            throw new ConflictException("category-name-taken");
        }
    }

    private static void requireRoom(List<CategoryEntity> active) {
        if (active.size() >= MAX_CATEGORIES) {
            throw new UnprocessableEntityException("too-many-categories");
        }
    }

    /** Writes the change, which increments the version we return. */
    private Category flushed(CategoryEntity category) {
        categories.flush();
        return toCategory(category);
    }

    private static Category toCategory(CategoryEntity entity) {
        return new Category(
                entity.id(),
                entity.kind(),
                entity.name(),
                entity.color(),
                entity.icon(),
                entity.sortOrder(),
                entity.deletedAt(),
                versionOf(entity));
    }

    private static long versionOf(CategoryEntity entity) {
        return Objects.requireNonNull(entity.version(), "version of a saved category");
    }
}
