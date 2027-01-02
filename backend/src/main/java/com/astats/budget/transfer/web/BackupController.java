package com.astats.budget.transfer.web;

import com.astats.api.BackupApi;
import com.astats.api.model.RestoreMode;
import com.astats.api.model.RestoreResult;
import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.transfer.internal.AccountExport;
import com.astats.budget.transfer.internal.AccountFile;
import com.astats.budget.transfer.internal.AccountFileReader;
import com.astats.budget.transfer.internal.AccountRestore;
import com.astats.budget.transfer.internal.AccountRestore.Mode;
import com.astats.budget.transfer.internal.AccountRestore.Result;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.core.JacksonException;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class BackupController implements BackupApi {

    private final AccountExport export;
    private final AccountFileReader reader;
    private final AccountRestore restore;
    private final AuditTrail audit;
    private final Clock clock;
    private final Downloads downloads;
    private final HttpServletRequest request;

    /** @param request stands for the current one of each thread */
    BackupController(
            AccountExport export,
            AccountFileReader reader,
            AccountRestore restore,
            AuditTrail audit,
            Clock clock,
            Downloads downloads,
            HttpServletRequest request) {
        this.export = export;
        this.reader = reader;
        this.restore = restore;
        this.audit = audit;
        this.clock = clock;
        this.downloads = downloads;
        this.request = request;
    }

    @Override
    public ResponseEntity<StreamingResponseBody> exportAccount() {
        // First: an export that breaks off has given out data too.
        audit.record(AuditEvent.DATA_EXPORTED);
        String fileName = "budget-account-" + LocalDate.now(clock) + ".json";
        return downloads.of(MediaType.APPLICATION_JSON, fileName, export::write);
    }

    @Override
    public ResponseEntity<RestoreResult> restoreAccount(RestoreMode mode, InputStreamResource file) {
        Result result = restore.restore(read(file), Mode.valueOf(mode.name()));
        return ResponseEntity.ok(new RestoreResult()
                .addedCategories(result.addedCategories())
                .updatedCategories(result.updatedCategories())
                .addedTransactions(result.addedTransactions())
                .updatedTransactions(result.updatedTransactions()));
    }

    private AccountFile read(InputStreamResource file) {
        try {
            return reader.read(file.getInputStream());
        } catch (JacksonException e) {
            // What Spring throws for a body that it reads itself, so it gets the same answer.
            throw new HttpMessageNotReadableException("account export", e, new ServletServerHttpRequest(request));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
