package com.astats.budget.transfer.internal;

import com.astats.budget.transfer.internal.ImportJob.NewCategory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The categories in a file that the user doesn't have, each named as where it occurs first. */
final class NewCategories {

    /** As many as a user can have. */
    static final int MAX = 200;

    private final Map<String, NewCategory> byKey = new LinkedHashMap<>();

    void add(String key, FileRow.Valid row, boolean duplicate) {
        NewCategory known = byKey.get(key);
        if (known == null) {
            byKey.put(key, new NewCategory(row.kind(), row.category(), duplicate));
        } else if (known.onlyDuplicates() && !duplicate) {
            byKey.put(key, new NewCategory(known.kind(), known.name(), false));
        }
    }

    /** The first of them, with those that are needed in any case before the others. */
    List<NewCategory> list() {
        return byKey.values().stream()
                .sorted((a, b) -> Boolean.compare(a.onlyDuplicates(), b.onlyDuplicates()))
                .limit(MAX)
                .toList();
    }
}
