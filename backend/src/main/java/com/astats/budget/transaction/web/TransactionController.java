package com.astats.budget.transaction.web;

import com.astats.api.TransactionsApi;
import com.astats.api.model.TransactionCreate;
import com.astats.api.model.TransactionFilter;
import com.astats.api.model.TransactionPage;
import com.astats.api.model.TransactionPatch;
import com.astats.api.model.TransactionQuery;
import com.astats.api.model.TransactionSort;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.web.ETags;
import com.astats.budget.transaction.internal.TransactionService;
import com.astats.budget.transaction.internal.TransactionService.Changes;
import com.astats.budget.transaction.internal.TransactionService.Filter;
import com.astats.budget.transaction.internal.TransactionService.NewTransaction;
import com.astats.budget.transaction.internal.TransactionService.Page;
import com.astats.budget.transaction.internal.TransactionService.Sort;
import com.astats.budget.transaction.internal.TransactionService.Transaction;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class TransactionController implements TransactionsApi {

    private final TransactionService transactions;

    TransactionController(TransactionService transactions) {
        this.transactions = transactions;
    }

    @Override
    public ResponseEntity<TransactionPage> searchTransactions(TransactionQuery body) {
        // The contract has defaults for these, and an explicit null is refused (JsonConfiguration).
        TransactionSort sort = Objects.requireNonNull(body.getSort());
        int page = Objects.requireNonNull(body.getPage());
        int size = Objects.requireNonNull(body.getSize());
        Page found = transactions.list(toFilter(body.getFilter()), toSort(sort), page, size);
        return ResponseEntity.ok(new TransactionPage()
                .items(found.items().stream().map(TransactionController::toDto).toList())
                .page(page)
                .size(size)
                .totalItems(found.totalItems()));
    }

    @Override
    public ResponseEntity<com.astats.api.model.Transaction> createTransaction(
            TransactionCreate body, @Nullable UUID idempotencyKey) {
        var request = new NewTransaction(
                Kind.fromApiValue(body.getKind().getValue()),
                AmountMinor.of(body.getAmountMinor()),
                body.getCurrency(),
                body.getCategoryId(),
                body.getDate(),
                Objects.requireNonNullElse(body.getNote(), ""));
        Transaction created = transactions.create(request, idempotencyKey);
        // Relative: the app doesn't trust the request's host name (ADR 0009).
        URI location = URI.create(PATH_CREATE_TRANSACTION + "/" + created.id());
        return withETag(ResponseEntity.created(location), created);
    }

    @Override
    public ResponseEntity<com.astats.api.model.Transaction> getTransaction(UUID transactionId) {
        return withETag(ResponseEntity.ok(), transactions.get(transactionId));
    }

    @Override
    public ResponseEntity<com.astats.api.model.Transaction> updateTransaction(
            String ifMatch, UUID transactionId, TransactionPatch body) {
        com.astats.api.model.Kind kind = body.getKind();
        Long amount = body.getAmountMinor();
        var changes = new Changes(
                kind == null ? null : Kind.fromApiValue(kind.getValue()),
                amount == null ? null : AmountMinor.of(amount),
                body.getCurrency(),
                body.getCategoryId(),
                body.getDate(),
                body.getNote());
        return withETag(ResponseEntity.ok(), transactions.update(transactionId, changes, ETags.version(ifMatch)));
    }

    @Override
    public ResponseEntity<Void> deleteTransaction(String ifMatch, UUID transactionId) {
        transactions.delete(transactionId, ETags.version(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<com.astats.api.model.Transaction> restoreTransaction(UUID transactionId) {
        return withETag(ResponseEntity.ok(), transactions.restore(transactionId));
    }

    private static Filter toFilter(@Nullable TransactionFilter filter) {
        if (filter == null) {
            return new Filter(null, List.of(), null, null, "");
        }
        com.astats.api.model.Kind kind = filter.getKind();
        return new Filter(
                kind == null ? null : Kind.fromApiValue(kind.getValue()),
                Objects.requireNonNullElse(filter.getCategoryIds(), List.of()),
                filter.getDateFrom(),
                filter.getDateTo(),
                Objects.requireNonNullElse(filter.getText(), ""));
    }

    private static Sort toSort(TransactionSort sort) {
        return switch (sort) {
            case DATE_ASC -> Sort.DATE_ASC;
            case DATE_DESC -> Sort.DATE_DESC;
            case AMOUNT_ASC -> Sort.AMOUNT_ASC;
            case AMOUNT_DESC -> Sort.AMOUNT_DESC;
            case CATEGORY_ASC -> Sort.CATEGORY_ASC;
            case CATEGORY_DESC -> Sort.CATEGORY_DESC;
            case KIND_ASC -> Sort.KIND_ASC;
            case KIND_DESC -> Sort.KIND_DESC;
        };
    }

    private static ResponseEntity<com.astats.api.model.Transaction> withETag(
            ResponseEntity.BodyBuilder response, Transaction transaction) {
        return response.eTag(ETags.of(transaction.version())).body(toDto(transaction));
    }

    private static com.astats.api.model.Transaction toDto(Transaction transaction) {
        return new com.astats.api.model.Transaction()
                .id(transaction.id())
                .kind(com.astats.api.model.Kind.fromValue(transaction.kind().apiValue()))
                .amountMinor(transaction.amountMinor())
                .currency(transaction.currency())
                .categoryId(transaction.categoryId())
                .date(transaction.date())
                .note(transaction.note());
    }
}
