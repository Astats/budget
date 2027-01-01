package com.astats.budget.category;

import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.Kind;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * All of the current user's categories, for the module that exports and restores accounts. Runs in the caller's
 * transaction. To restore: {@link #lock}, perhaps {@link #deleteAll}, then {@link #add} or {@link #merge}, then the
 * transactions, and at the end {@link #settle}.
 */
public interface CategoryBackup {

    /** A category with everything that is stored of it. */
    record Stored(
            UUID id,
            Kind kind,
            String name,
            String color,
            CategoryIcon icon,
            int sortOrder,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deletedAt) {}

    /** What became of the given categories: {@code ids} has the id that each of their ids stands for now. */
    record Restored(Map<UUID, UUID> ids, int added, int updated) {

        public Restored {
            ids = Map.copyOf(ids);
        }
    }

    /** Also the deleted ones. */
    List<Stored> all();

    /** Until the transaction ends, no one else can change this user's categories or add transactions. */
    void lock();

    /** Delete their transactions first. Like any other deletion, it can be undone. */
    void deleteAll();

    /** Adds all with new ids. The names of those that aren't deleted must be free. */
    Restored add(List<Stored> categories);

    /**
     * Of a category that the user has (by id), the newer version wins. Another one becomes the active category with its
     * name, or is added with a new id. Names are unique: if a newer name is taken, an active category keeps its old
     * name, and a deleted one stays deleted and stands for the one with the name.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException {@code export-inconsistent} if the kinds of a
     *     category differ
     */
    Restored merge(List<Stored> categories);

    /**
     * Repairs what a merge can leave behind: a deleted category with active transactions. They move to the active
     * category with its name, or it becomes active again.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException {@code too-many-categories}
     */
    void settle(Collection<UUID> ids);
}
