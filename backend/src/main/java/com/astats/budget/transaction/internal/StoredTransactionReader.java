package com.astats.budget.transaction.internal;

import com.astats.budget.shared.CurrentUser;
import com.astats.budget.transaction.TransactionReader;
import com.astats.budget.transaction.TransactionSelection;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class StoredTransactionReader implements TransactionReader {

    private final TransactionSearch search;
    private final CurrentUser currentUser;

    StoredTransactionReader(TransactionSearch search, CurrentUser currentUser) {
        this.search = search;
        this.currentUser = currentUser;
    }

    @Override
    @Transactional(readOnly = true)
    public void forEach(TransactionSelection selection, Consumer<Row> action) {
        search.forEach(currentUser.requireId(), selection, action);
    }
}
