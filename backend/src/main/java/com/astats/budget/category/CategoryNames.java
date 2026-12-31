package com.astats.budget.category;

import com.astats.budget.shared.Kind;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The current user's categories by name, for data that comes without their ids. Runs in the caller's transaction. */
public interface CategoryNames {

    /** Valid as in the contract's {@code CategoryName}. */
    record Name(Kind kind, String name) {}

    /**
     * What a name stands for.
     *
     * @param key the same for names of one category, which differ only in upper and lower case
     * @param id null if the user doesn't have the category
     */
    record Match(String key, @Nullable UUID id) {}

    /** The id for every name, and how many categories were created for that. */
    record Resolved(Map<Name, UUID> ids, int created) {

        public Resolved {
            ids = Map.copyOf(ids);
        }
    }

    /**
     * Makes changes to the user's categories wait until the transaction ends, as {@link CategoryLookup#holdCategories}.
     */
    void hold();

    /** Has an entry for every name. */
    Map<Name, Match> find(Collection<Name> names);

    /**
     * Creates the categories that the user doesn't have, spelled as the first of their names. Until the transaction ends, no one else can change this
     * user's categories.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException {@code too-many-categories}
     */
    Resolved findOrCreate(Collection<Name> names);
}
