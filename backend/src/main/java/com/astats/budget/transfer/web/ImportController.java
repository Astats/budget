package com.astats.budget.transfer.web;

import com.astats.api.ImportsApi;
import com.astats.api.model.ImportCategory;
import com.astats.api.model.ImportCommit;
import com.astats.api.model.ImportError;
import com.astats.api.model.ImportResult;
import com.astats.api.model.ImportRow;
import com.astats.api.model.ImportSummary;
import com.astats.api.model.Kind;
import com.astats.budget.transfer.internal.FileFormat;
import com.astats.budget.transfer.internal.ImportErrorsCsv;
import com.astats.budget.transfer.internal.ImportJob;
import com.astats.budget.transfer.internal.ImportService;
import com.astats.budget.transfer.internal.ImportService.Options;
import com.astats.budget.transfer.internal.ImportService.Result;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ImportController implements ImportsApi {

    private final ImportService imports;
    private final ImportErrorsCsv errors;
    private final Clock clock;
    private final Downloads downloads;

    ImportController(ImportService imports, ImportErrorsCsv errors, Clock clock, Downloads downloads) {
        this.imports = imports;
        this.errors = errors;
        this.clock = clock;
        this.downloads = downloads;
    }

    /** The content type that the browser declares isn't looked at: the content decides. */
    @Override
    public ResponseEntity<com.astats.api.model.ImportJob> createImport(MultipartFile file) {
        ImportJob job = imports.create(UploadName.clean(file.getOriginalFilename()), file);
        return ResponseEntity.created(URI.create(PATH_CREATE_IMPORT + "/" + job.id()))
                .body(toDto(job));
    }

    @Override
    public ResponseEntity<com.astats.api.model.ImportJob> getImport(UUID importId) {
        return ResponseEntity.ok(toDto(imports.get(importId)));
    }

    @Override
    public ResponseEntity<Void> deleteImport(UUID importId) {
        imports.delete(importId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<StreamingResponseBody> exportImportErrors(UUID importId) {
        imports.requireExists(importId);
        String fileName = "budget-import-errors-" + LocalDate.now(clock) + ".csv";
        return downloads.of(Downloads.CSV, fileName, out -> errors.write(importId, out));
    }

    @Override
    public ResponseEntity<ImportResult> commitImport(UUID importId, ImportCommit body, @Nullable UUID idempotencyKey) {
        var options = new Options(body.getSkipDuplicates(), body.getCreateMissingCategories());
        Result result = imports.commit(importId, options, idempotencyKey);
        return ResponseEntity.ok(new ImportResult()
                .imported(result.imported())
                .skippedDuplicates(result.skippedDuplicates())
                .skippedWithoutCategory(result.skippedWithoutCategory())
                .createdCategories(result.createdCategories()));
    }

    private static com.astats.api.model.ImportJob toDto(ImportJob job) {
        ImportJob.Summary summary = job.summary();
        return new com.astats.api.model.ImportJob()
                .id(job.id())
                .status(
                        job.committed()
                                ? com.astats.api.model.ImportJob.StatusEnum.COMMITTED
                                : com.astats.api.model.ImportJob.StatusEnum.PREVIEWED)
                .format(toDto(summary.format()))
                .fileName(job.fileName())
                .expiresAt(job.expiresAt().atOffset(ZoneOffset.UTC))
                .summary(new ImportSummary()
                        .valid(summary.valid())
                        .duplicates(summary.duplicates())
                        .invalid(summary.invalid())
                        .errors(summary.errors())
                        .validWithoutCategory(summary.validWithoutCategory())
                        .duplicatesWithoutCategory(summary.duplicatesWithoutCategory()))
                .newCategories(summary.newCategories().stream()
                        .map(category -> new ImportCategory()
                                .kind(toDto(category.kind()))
                                .name(category.name())
                                .onlyDuplicates(category.onlyDuplicates()))
                        .toList())
                .rows(job.rows().stream().map(ImportController::toDto).toList())
                .errors(job.errors().stream().map(ImportController::toDto).toList());
    }

    private static com.astats.api.model.ImportJob.FormatEnum toDto(FileFormat format) {
        return switch (format) {
            case BUDGET_CLOUD -> com.astats.api.model.ImportJob.FormatEnum.BUDGET_CLOUD;
            case MONEFY -> com.astats.api.model.ImportJob.FormatEnum.MONEFY;
        };
    }

    private static Kind toDto(com.astats.budget.shared.Kind kind) {
        return Kind.fromValue(kind.apiValue());
    }

    private static ImportRow toDto(ImportJob.Row row) {
        return new ImportRow()
                .row(row.number())
                .kind(toDto(row.kind()))
                .amountMinor(row.amountMinor())
                .currency(row.currency())
                .category(row.category())
                .date(row.date())
                .note(row.note())
                .duplicate(row.duplicate())
                .newCategory(row.newCategory());
    }

    private static ImportError toDto(ImportJob.ErrorAt error) {
        return new ImportError()
                .row(error.row())
                .column(ImportError.ColumnEnum.fromValue(error.error().column().apiValue()))
                .code(ImportError.CodeEnum.fromValue(error.error().code().apiValue()));
    }
}
