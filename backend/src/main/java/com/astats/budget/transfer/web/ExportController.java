package com.astats.budget.transfer.web;

import com.astats.api.ExportsApi;
import com.astats.api.model.TransactionFilter;
import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.transaction.TransactionSelection;
import com.astats.budget.transfer.internal.TransactionCsv;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExportController implements ExportsApi {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final TransactionCsv csv;
    private final AuditTrail audit;
    private final Clock clock;

    ExportController(TransactionCsv csv, AuditTrail audit, Clock clock) {
        this.csv = csv;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<StreamingResponseBody> exportTransactions(TransactionFilter filter) {
        // Everything that can be refused is refused here, before the response begins.
        TransactionSelection selection = TransactionSelection.of(filter);
        // First: an export that breaks off has given out data too.
        audit.record(AuditEvent.DATA_EXPORTED);
        // Nothing from the user is in the name. The day is the one in UTC, as in the reports (ADR 0013).
        String fileName = "budget-transactions-" + LocalDate.now(clock) + ".csv";
        HttpServletResponse response = currentResponse();
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(out -> {
                    // Begins the response, and with it Spring Session saves the session. That must not happen
                    // within the transaction that reads the rows (ADR 0020). Spring ignores out.flush().
                    response.flushBuffer();
                    csv.write(selection, out);
                });
    }

    /** Asked for here because the body is written by another thread, which has no current request. */
    private static HttpServletResponse currentResponse() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return Objects.requireNonNull(attributes.getResponse());
    }
}
