package com.astats.budget.transfer.web;

import com.astats.api.ExportsApi;
import com.astats.api.model.TransactionFilter;
import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.transaction.TransactionSelection;
import com.astats.budget.transfer.internal.TransactionCsv;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExportController implements ExportsApi {

    private final TransactionCsv csv;
    private final AuditTrail audit;
    private final Clock clock;
    private final Downloads downloads;

    ExportController(TransactionCsv csv, AuditTrail audit, Clock clock, Downloads downloads) {
        this.csv = csv;
        this.audit = audit;
        this.clock = clock;
        this.downloads = downloads;
    }

    @Override
    public ResponseEntity<StreamingResponseBody> exportTransactions(TransactionFilter filter) {
        // Everything that can be refused is refused here, before the response begins.
        TransactionSelection selection = TransactionSelection.of(filter);
        // First: an export that breaks off has given out data too.
        audit.record(AuditEvent.DATA_EXPORTED);
        // Nothing from the user is in the name. The day is the one in UTC, as in the reports (ADR 0013).
        String fileName = "budget-transactions-" + LocalDate.now(clock) + ".csv";
        return downloads.of(Downloads.CSV, fileName, out -> csv.write(selection, out));
    }
}
