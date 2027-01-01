package com.astats.budget.category.internal;

import com.astats.budget.category.CategoryBackup;
import com.astats.budget.category.CategoryNames;
import com.astats.budget.category.CategoryNames.Match;
import com.astats.budget.category.CategoryNames.Name;
import com.astats.budget.category.CategoryUsage;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.UnprocessableEntityException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** With a query for each name that is looked up: a user has few categories. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class StoredCategoryBackup implements CategoryBackup {

    private final CategoryRepository categories;
    private final CategoryNames names;
    private final CategoryUsage usage;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;

    StoredCategoryBackup(
            CategoryRepository categories,
            CategoryNames names,
            CategoryUsage usage,
            CurrentUser currentUser,
            IdGenerator ids,
            Clock clock) {
        this.categories = categories;
        this.names = names;
        this.usage = usage;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public List<Stored> all() {
        return categories.list(currentUser.requireId(), true).stream()
                .map(category -> new Stored(
                        category.id(),
                        category.kind(),
                        category.name(),
                        category.color(),
                        CategoryIcon.fromKey(category.icon()),
                        category.sortOrder(),
                        category.createdAt(),
                        category.updatedAt(),
                        category.deletedAt()))
                .toList();
    }

    @Override
    public void lock() {
        categories.lockAll(currentUser.requireId());
    }

    @Override
    public void deleteAll() {
        Instant now = clock.instant();
        categories.list(currentUser.requireId(), false).forEach(category -> category.delete(now));
        categories.flush(); // Hibernate would insert the new ones first, whose names aren't free yet
    }

    @Override
    public Restored add(List<Stored> added) {
        Map<UUID, UUID> newIds = new HashMap<>();
        added.forEach(category -> newIds.put(category.id(), insert(category)));
        categories.flush(); // transactions are added without Hibernate
        return new Restored(newIds, added.size(), 0);
    }

    /**
     * First the user's own categories get their final names, all at once. Only then is it clear what the name of an
     * unknown one stands for. So the order of the given categories doesn't matter.
     */
    @Override
    public Restored merge(List<Stored> merged) {
        Map<UUID, CategoryEntity> existing = categories.list(currentUser.requireId(), true).stream()
                .collect(Collectors.toMap(CategoryEntity::id, Function.identity()));
        List<Stored> newer = merged.stream()
                .filter(category -> isNewer(category, existing.get(category.id())))
                .toList();
        Set<UUID> updated = update(newer, existing);
        Map<UUID, UUID> targets = new HashMap<>();
        int added = 0;
        for (Stored category : merged) {
            boolean isOwn = existing.containsKey(category.id());
            // A newer version that isn't stored: its category is deleted, and the name belongs to another one.
            boolean isLeftOut = isOwn && newer.contains(category) && !updated.contains(category.id());
            Optional<CategoryEntity> namesake =
                    category.deletedAt() == null && (!isOwn || isLeftOut) ? activeNamesake(category) : Optional.empty();
            if (namesake.isPresent()) {
                targets.put(category.id(), namesake.get().id());
            } else if (isOwn) {
                targets.put(category.id(), category.id());
            } else {
                targets.put(category.id(), insert(category));
                added++;
            }
        }
        categories.flush();
        return new Restored(targets, added, updated.size());
    }

    @Override
    public void settle(Collection<UUID> settled) {
        UUID userId = currentUser.requireId();
        for (CategoryEntity category : categories.list(userId, true)) {
            if (category.deletedAt() == null || !settled.contains(category.id()) || !usage.isInUse(category.id())) {
                continue;
            }
            categories
                    .findActiveByName(userId, category.kind(), category.name())
                    .ifPresentOrElse(
                            namesake -> usage.moveTransactions(category.id(), namesake.id()),
                            () -> category.restore(clock.instant()));
        }
        if (categories.list(userId, false).size() > CategoryService.MAX_CATEGORIES) {
            throw new UnprocessableEntityException("too-many-categories");
        }
    }

    private static boolean isNewer(Stored category, @Nullable CategoryEntity own) {
        if (own == null) {
            return false;
        }
        if (own.kind() != category.kind()) {
            throw new UnprocessableEntityException("export-inconsistent");
        }
        return category.updatedAt().isAfter(own.updatedAt());
    }

    /** Returns the ids of those that are updated. */
    private Set<UUID> update(List<Stored> newer, Map<UUID, CategoryEntity> existing) {
        Map<UUID, String> finalNames = finalNames(newer, existing);
        List<Stored> stored = newer.stream()
                .filter(category -> finalNames.containsKey(category.id()))
                .toList();
        // The unique index looks at every single statement. While they are deleted, categories can even swap names.
        Instant now = clock.instant();
        stored.stream()
                .map(category -> Objects.requireNonNull(existing.get(category.id())))
                .filter(own -> own.deletedAt() == null)
                .forEach(own -> own.delete(now));
        categories.flush();
        for (Stored category : stored) {
            Objects.requireNonNull(existing.get(category.id()))
                    .replaceWith(category, Objects.requireNonNull(finalNames.get(category.id())));
        }
        categories.flush();
        return stored.stream().map(Stored::id).collect(Collectors.toSet());
    }

    /**
     * The names after the update. An active category whose new name is taken keeps its old one, which may in turn be the
     * new name of another. A deleted one has no name to keep, so it is left out.
     */
    private Map<UUID, String> finalNames(List<Stored> newer, Map<UUID, CategoryEntity> existing) {
        Map<UUID, String> finalNames = new HashMap<>();
        newer.forEach(category -> finalNames.put(category.id(), category.name()));
        Map<Name, Match> keys = names.find(Stream.concat(
                        newer.stream().map(category -> new Name(category.kind(), category.name())),
                        existing.values().stream().map(own -> new Name(own.kind(), own.name())))
                .collect(Collectors.toSet()));
        Set<String> taken = existing.values().stream()
                .filter(own -> own.deletedAt() == null && !finalNames.containsKey(own.id()))
                .map(own -> key(keys, own.kind(), own.name()))
                .collect(Collectors.toCollection(HashSet::new));
        List<Stored> waiting =
                newer.stream().filter(category -> category.deletedAt() == null).toList();
        boolean changed = true;
        while (changed) {
            List<Stored> refused = waiting.stream()
                    .filter(category -> taken.contains(key(keys, category.kind(), category.name())))
                    .toList();
            for (Stored category : refused) {
                CategoryEntity own = Objects.requireNonNull(existing.get(category.id()));
                if (own.deletedAt() == null) {
                    finalNames.put(own.id(), own.name());
                    taken.add(key(keys, own.kind(), own.name()));
                } else {
                    finalNames.remove(own.id());
                }
            }
            waiting = waiting.stream()
                    .filter(category -> !refused.contains(category))
                    .toList();
            changed = !refused.isEmpty();
        }
        return finalNames;
    }

    private static String key(Map<Name, Match> keys, Kind kind, String name) {
        return Objects.requireNonNull(keys.get(new Name(kind, name))).key();
    }

    private UUID insert(Stored category) {
        return categories.save(new CategoryEntity(ids.newId(), category)).id();
    }

    private Optional<CategoryEntity> activeNamesake(Stored category) {
        return categories.findActiveByName(currentUser.requireId(), category.kind(), category.name());
    }
}
