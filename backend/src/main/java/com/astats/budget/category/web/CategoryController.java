package com.astats.budget.category.web;

import com.astats.api.CategoriesApi;
import com.astats.api.model.CategoryCreate;
import com.astats.api.model.CategoryList;
import com.astats.api.model.CategoryOrder;
import com.astats.api.model.CategoryPatch;
import com.astats.api.model.CategoryReassignment;
import com.astats.api.model.ReassignmentResult;
import com.astats.budget.category.internal.CategoryService;
import com.astats.budget.category.internal.CategoryService.Category;
import com.astats.budget.category.internal.CategoryService.Changes;
import com.astats.budget.category.internal.CategoryService.NewCategory;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.web.ETags;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class CategoryController implements CategoriesApi {

    private final CategoryService categories;

    CategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @Override
    public ResponseEntity<CategoryList> listCategories(Boolean includeDeleted) {
        return ResponseEntity.ok(new CategoryList()
                .items(categories.list(includeDeleted).stream()
                        .map(CategoryController::toDto)
                        .toList()));
    }

    @Override
    public ResponseEntity<com.astats.api.model.Category> createCategory(CategoryCreate body) {
        Category created = categories.create(new NewCategory(
                kind(body.getKind()),
                body.getName(),
                body.getColor(),
                CategoryIcon.fromKey(body.getIcon().getValue())));
        // Relative: the app doesn't trust the request's host name (ADR 0009).
        return withETag(ResponseEntity.created(URI.create(PATH_LIST_CATEGORIES + "/" + created.id())), created);
    }

    @Override
    public ResponseEntity<com.astats.api.model.Category> getCategory(UUID categoryId) {
        return withETag(ResponseEntity.ok(), categories.get(categoryId));
    }

    @Override
    public ResponseEntity<com.astats.api.model.Category> updateCategory(
            String ifMatch, UUID categoryId, CategoryPatch body) {
        var changes = new Changes(body.getName(), body.getColor(), icon(body.getIcon()));
        return withETag(ResponseEntity.ok(), categories.update(categoryId, changes, ETags.version(ifMatch)));
    }

    @Override
    public ResponseEntity<Void> deleteCategory(String ifMatch, UUID categoryId) {
        categories.delete(categoryId, ETags.version(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<com.astats.api.model.Category> restoreCategory(UUID categoryId) {
        return withETag(ResponseEntity.ok(), categories.restore(categoryId));
    }

    @Override
    public ResponseEntity<ReassignmentResult> reassignCategory(UUID categoryId, CategoryReassignment body) {
        int moved = categories.reassign(categoryId, body.getTargetId());
        return ResponseEntity.ok(new ReassignmentResult().movedTransactions(moved));
    }

    @Override
    public ResponseEntity<Void> reorderCategories(CategoryOrder body) {
        categories.reorder(kind(body.getKind()), body.getIds());
        return ResponseEntity.noContent().build();
    }

    private static Kind kind(com.astats.api.model.Kind kind) {
        return Kind.fromApiValue(kind.getValue());
    }

    private static @Nullable CategoryIcon icon(com.astats.api.model.@Nullable CategoryIcon icon) {
        return icon == null ? null : CategoryIcon.fromKey(icon.getValue());
    }

    private static ResponseEntity<com.astats.api.model.Category> withETag(
            ResponseEntity.BodyBuilder response, Category category) {
        return response.eTag(ETags.of(category.version())).body(toDto(category));
    }

    private static com.astats.api.model.Category toDto(Category category) {
        Instant deletedAt = category.deletedAt();
        return new com.astats.api.model.Category()
                .id(category.id())
                .kind(com.astats.api.model.Kind.fromValue(category.kind().apiValue()))
                .name(category.name())
                .color(category.color())
                .icon(com.astats.api.model.CategoryIcon.fromValue(category.icon()))
                .sortOrder(category.sortOrder())
                .deletedAt(deletedAt == null ? null : deletedAt.atOffset(ZoneOffset.UTC));
    }
}
