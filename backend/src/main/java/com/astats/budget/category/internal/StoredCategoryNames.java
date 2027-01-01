package com.astats.budget.category.internal;

import com.astats.budget.category.CategoryNames;
import com.astats.budget.category.internal.CategoryService.NewCategory;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.Kind;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class StoredCategoryNames implements CategoryNames {

    /** As in IWA-2. The user can change them later. */
    private static final String COLOR = "#64748b";

    private static final CategoryIcon ICON = CategoryIcon.TAG;

    private record Wanted(String kind, String name) {}

    private final CategoryRepository categories;
    private final CategoryService service;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CurrentUser currentUser;

    StoredCategoryNames(
            CategoryRepository categories,
            CategoryService service,
            JdbcClient jdbc,
            JsonMapper json,
            CurrentUser currentUser) {
        this.categories = categories;
        this.service = service;
        this.jdbc = jdbc;
        this.json = json;
        this.currentUser = currentUser;
    }

    @Override
    public void hold() {
        categories.lockAllShared(currentUser.requireId());
    }

    /** Leaves upper and lower case to the database, whose rules the unique index follows. Java's differ. */
    @Override
    public Map<Name, Match> find(Collection<Name> names) {
        List<Wanted> wanted = names.stream()
                .map(name -> new Wanted(name.kind().apiValue(), name.name()))
                .toList();
        Map<Name, Match> matches = new HashMap<>();
        jdbc.sql("""
                        SELECT w.kind, w.name, w.kind || ':' || lower(w.name) AS key, c.id
                        FROM jsonb_to_recordset(CAST(:names AS jsonb)) AS w (kind text, name text)
                        LEFT JOIN categories c ON c.user_id = :userId AND c.kind = w.kind
                            AND lower(c.name) = lower(w.name) AND c.deleted_at IS NULL""")
                .param("names", json.writeValueAsString(wanted))
                .param("userId", currentUser.requireId())
                .query(row -> {
                    Name name = new Name(Kind.fromApiValue(row.getString("kind")), row.getString("name"));
                    @Nullable UUID id = row.getObject("id", UUID.class);
                    matches.put(name, new Match(row.getString("key"), id));
                });
        return matches;
    }

    @Override
    public Resolved findOrCreate(Collection<Name> names) {
        categories.lockAll(currentUser.requireId());
        Map<Name, UUID> ids = new HashMap<>();
        Map<String, UUID> created = new HashMap<>();
        Map<Name, Match> matches = find(names);
        for (Name name : names) {
            Match match = Objects.requireNonNull(matches.get(name));
            UUID id = match.id();
            ids.put(name, id != null ? id : created.computeIfAbsent(match.key(), key -> create(name)));
        }
        return new Resolved(ids, created.size());
    }

    private UUID create(Name name) {
        return service.create(new NewCategory(name.kind(), name.name(), COLOR, ICON))
                .id();
    }
}
