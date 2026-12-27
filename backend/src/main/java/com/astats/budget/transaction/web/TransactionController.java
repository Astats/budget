package com.astats.budget.transaction.web;

import com.astats.api.TransactionsApi;
import com.astats.api.model.TransactionCreate;
import com.astats.api.model.TransactionPatch;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.web.ETags;
import com.astats.budget.transaction.internal.TransactionService;
import com.astats.budget.transaction.internal.TransactionService.Changes;
import com.astats.budget.transaction.internal.TransactionService.NewTransaction;
import com.astats.budget.transaction.internal.TransactionService.Transaction;
import java.net.URI;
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
