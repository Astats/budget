package com.astats.budget.transfer.internal;

import com.astats.api.model.ExportedCategory;
import com.astats.api.model.ExportedTransaction;
import com.astats.api.model.Settings;
import com.astats.api.model.Theme;
import com.astats.budget.account.SettingsBackup;
import com.astats.budget.category.CategoryBackup;
import com.astats.budget.transaction.TransactionBackup;
import io.micrometer.observation.annotation.Observed;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/** The current user's account as a JSON file (BUILD_PLAN §4.5). {@link AccountFileReader} reads it. */
@Service
@Observed
public class AccountExport {

    private final SettingsBackup settings;
    private final CategoryBackup categories;
    private final TransactionBackup transactions;
    private final Clock clock;
    private final ObjectWriter json;

    AccountExport(
            SettingsBackup settings,
            CategoryBackup categories,
            TransactionBackup transactions,
            Clock clock,
            JsonMapper json) {
        this.settings = settings;
        this.categories = categories;
        this.transactions = transactions;
        this.clock = clock;
        // Otherwise a failure halfway would still add the brackets that are missing, and end the response normally.
        this.json = json.writer()
                .without(StreamWriteFeature.AUTO_CLOSE_CONTENT)
                .without(StreamWriteFeature.AUTO_CLOSE_TARGET);
    }

    /**
     * Writes while it reads, so after a failure {@code out} has received the beginning of the file. By default, every
     * query would see what was committed before it: a transaction could be in the file without its new category.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void write(OutputStream out) {
        try (JsonGenerator file = json.createGenerator(out)) {
            file.writeStartObject();
            file.writeStringProperty("format", AccountFile.FORMAT);
            file.writeNumberProperty("version", AccountFile.VERSION);
            file.writePOJOProperty("exportedAt", OffsetDateTime.now(clock));
            file.writePOJOProperty("settings", toDto(settings.read()));
            file.writeArrayPropertyStart("categories");
            categories.all().forEach(category -> file.writePOJO(toDto(category)));
            file.writeEndArray();
            file.writeArrayPropertyStart("transactions");
            transactions.forEach(transaction -> file.writePOJO(toDto(transaction)));
            file.writeEndArray();
            file.writeEndObject();
        }
    }

    private static Settings toDto(SettingsBackup.Values values) {
        return new Settings()
                .baseCurrency(values.baseCurrency().code())
                .locale(values.locale())
                .theme(Theme.fromValue(values.theme()));
    }

    private static ExportedCategory toDto(CategoryBackup.Stored category) {
        return new ExportedCategory()
                .id(category.id())
                .kind(com.astats.api.model.Kind.fromValue(category.kind().apiValue()))
                .name(category.name())
                .color(category.color())
                .icon(com.astats.api.model.CategoryIcon.fromValue(
                        category.icon().key()))
                .sortOrder(category.sortOrder())
                .createdAt(utc(category.createdAt()))
                .updatedAt(utc(category.updatedAt()))
                .deletedAt(utcOrNull(category.deletedAt()));
    }

    private static ExportedTransaction toDto(TransactionBackup.Stored transaction) {
        return new ExportedTransaction()
                .id(transaction.id())
                .kind(com.astats.api.model.Kind.fromValue(transaction.kind().apiValue()))
                .amountMinor(transaction.amount().value())
                .currency(transaction.currency().code())
                .categoryId(transaction.categoryId())
                .date(transaction.date())
                .note(transaction.note())
                .createdAt(utc(transaction.createdAt()))
                .updatedAt(utc(transaction.updatedAt()))
                .deletedAt(utcOrNull(transaction.deletedAt()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable OffsetDateTime utcOrNull(@Nullable Instant instant) {
        return instant == null ? null : utc(instant);
    }
}
