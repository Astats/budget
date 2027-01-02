package com.astats.budget.transfer.internal;

import com.astats.api.model.ExportedCategory;
import com.astats.api.model.ExportedTransaction;
import com.astats.api.model.Settings;
import com.astats.budget.account.SettingsBackup;
import com.astats.budget.category.CategoryBackup;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.InvalidValueException;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.UnprocessableEntityException;
import com.astats.budget.transaction.TransactionBackup;
import io.micrometer.observation.annotation.Observed;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an account export and checks everything that can be checked without the user's data. It reads one entry at a
 * time and stops at the first wrong one. So the objects in memory can't need much more than the file itself: {@code {}}
 * has 2 bytes, but would become an object with ten fields.
 */
@Service
@Observed
public class AccountFileReader {

    /** Deleted ones too, of which there can be any number. Each is looked up when it is restored. */
    private static final int MAX_CATEGORIES = 5_000;

    /** As many as a user can have. */
    private static final int MAX_ACTIVE_CATEGORIES = 200;

    private static final List<String> PROPERTIES =
            List.of("format", "version", "exportedAt", "settings", "categories", "transactions");

    private final JsonMapper json;
    private final Validator validator;

    AccountFileReader(JsonMapper json, Validator validator) {
        this.json = json;
        this.validator = validator;
    }

    /**
     * Doesn't need a transaction, so a slow upload doesn't occupy a database connection.
     *
     * @throws JacksonException if it isn't JSON, or a value has the wrong type
     * @throws InvalidValueException if a value is missing or not allowed
     * @throws UnprocessableEntityException {@code export-version-unsupported}, {@code export-too-large}, {@code
     *     export-inconsistent} or {@code too-many-categories}
     */
    public AccountFile read(InputStream in) {
        try (JsonParser file = json.createParser(in)) {
            if (file.nextToken() != JsonToken.START_OBJECT) {
                throw new StreamReadException(file, "not an object");
            }
            var content = new Content();
            while (file.nextToken() != JsonToken.END_OBJECT) {
                String property = file.currentName();
                file.nextToken();
                content.read(property, file);
            }
            if (file.nextToken() != null) {
                throw new StreamReadException(file, "more than one value");
            }
            return content.finish();
        }
    }

    private final class Content {

        private final Set<String> seen = new HashSet<>();
        private final List<CategoryBackup.Stored> categories = new ArrayList<>();
        private final List<TransactionBackup.Stored> transactions = new ArrayList<>();
        private SettingsBackup.@Nullable Values settings;

        void read(String property, JsonParser file) {
            if (!PROPERTIES.contains(property)) {
                throw new InvalidValueException(property, "unknown-property");
            }
            require(seen.add(property), property);
            switch (property) {
                case "format" ->
                    require(
                            file.currentToken() == JsonToken.VALUE_STRING
                                    && file.getString().equals(AccountFile.FORMAT),
                            property);
                case "version" -> checkVersion(file);
                case "exportedAt" -> value(property, file, OffsetDateTime.class);
                case "settings" -> settings = toSettings(value(property, file, Settings.class));
                case "categories" ->
                    entries(property, file, ExportedCategory.class, entry -> {
                        if (categories.size() == MAX_CATEGORIES) {
                            throw new UnprocessableEntityException("export-too-large");
                        }
                        categories.add(toCategory(entry, at(property, categories.size())));
                    });
                default ->
                    entries(
                            property,
                            file,
                            ExportedTransaction.class,
                            entry -> transactions.add(toTransaction(entry, at(property, transactions.size()))));
            }
        }

        AccountFile finish() {
            for (String property : PROPERTIES) {
                if (!seen.contains(property)) {
                    throw new InvalidValueException(property, "required");
                }
            }
            requireConsistent(categories, transactions);
            return new AccountFile(Objects.requireNonNull(settings), categories, transactions);
        }
    }

    /** Before anything that follows: a newer version may have other content. */
    private static void checkVersion(JsonParser file) {
        require(file.currentToken() == JsonToken.VALUE_NUMBER_INT, "version");
        int version = file.getIntValue();
        require(version >= 1, "version");
        if (version > AccountFile.VERSION) {
            throw new UnprocessableEntityException("export-version-unsupported");
        }
    }

    private static void requireConsistent(
            List<CategoryBackup.Stored> categories, List<TransactionBackup.Stored> transactions) {
        if (categories.stream().filter(category -> category.deletedAt() == null).count() > MAX_ACTIVE_CATEGORIES) {
            throw new UnprocessableEntityException("too-many-categories");
        }
        Map<UUID, CategoryBackup.Stored> byId = new HashMap<>();
        for (CategoryBackup.Stored category : categories) {
            requireConsistent(byId.put(category.id(), category) == null);
        }
        Set<UUID> ids = new HashSet<>();
        for (TransactionBackup.Stored transaction : transactions) {
            requireConsistent(ids.add(transaction.id()));
            CategoryBackup.Stored category = byId.get(transaction.categoryId());
            requireConsistent(category != null
                    && category.kind() == transaction.kind()
                    && (category.deletedAt() == null || transaction.deletedAt() != null));
        }
    }

    static void requireConsistent(boolean condition) {
        if (!condition) {
            throw new UnprocessableEntityException("export-inconsistent");
        }
    }

    private <T> void entries(String property, JsonParser file, Class<T> type, Consumer<T> action) {
        require(file.currentToken() == JsonToken.START_ARRAY, property);
        for (int i = 0; file.nextToken() != JsonToken.END_ARRAY; i++) {
            try {
                action.accept(valid(at(property, i), file, type));
            } catch (JacksonException e) {
                throw e.prependPath(this, i).prependPath(this, property);
            }
        }
    }

    private <T> T value(String property, JsonParser file, Class<T> type) {
        try {
            return valid(property, file, type);
        } catch (JacksonException e) {
            throw e.prependPath(this, property);
        }
    }

    /** With the rules of the contract, which the generated classes have as annotations. */
    private <T> T valid(String path, JsonParser file, Class<T> type) {
        @Nullable T value = json.readerFor(type)
                .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(file);
        if (value == null) {
            throw new InvalidValueException(path, "required");
        }
        Optional<ConstraintViolation<T>> first = validator.validate(value).stream()
                .min(Comparator.comparing(
                        violation -> violation.getPropertyPath().toString()));
        if (first.isPresent()) {
            throw new InvalidValueException(
                    path + "." + first.get().getPropertyPath(),
                    first.get().getInvalidValue() == null ? "required" : "invalid");
        }
        return value;
    }

    private static SettingsBackup.Values toSettings(Settings settings) {
        return new SettingsBackup.Values(
                currency(settings.getBaseCurrency(), "settings.baseCurrency"),
                settings.getLocale(),
                settings.getTheme().getValue());
    }

    private static CategoryBackup.Stored toCategory(ExportedCategory category, String path) {
        return new CategoryBackup.Stored(
                category.getId(),
                Kind.fromApiValue(category.getKind().getValue()),
                category.getName(),
                category.getColor(),
                CategoryIcon.fromKey(category.getIcon().getValue()),
                category.getSortOrder(),
                instant(category.getCreatedAt(), path + ".createdAt"),
                instant(category.getUpdatedAt(), path + ".updatedAt"),
                instantOrNull(category.getDeletedAt(), path + ".deletedAt"));
    }

    private static TransactionBackup.Stored toTransaction(ExportedTransaction transaction, String path) {
        LocalDate date = transaction.getDate();
        requireYear(date.getYear(), path + ".date");
        return new TransactionBackup.Stored(
                transaction.getId(),
                Kind.fromApiValue(transaction.getKind().getValue()),
                AmountMinor.of(transaction.getAmountMinor()),
                currency(transaction.getCurrency(), path + ".currency"),
                transaction.getCategoryId(),
                date,
                transaction.getNote(),
                instant(transaction.getCreatedAt(), path + ".createdAt"),
                instant(transaction.getUpdatedAt(), path + ".updatedAt"),
                instantOrNull(transaction.getDeletedAt(), path + ".deletedAt"));
    }

    private static CurrencyCode currency(String code, String path) {
        require(CurrencyCode.isValid(code), path);
        return CurrencyCode.of(code);
    }

    private static Instant instant(OffsetDateTime time, String path) {
        requireYear(time.withOffsetSameInstant(ZoneOffset.UTC).getYear(), path);
        return time.toInstant();
    }

    private static @Nullable Instant instantOrNull(@Nullable OffsetDateTime time, String path) {
        return time == null ? null : instant(time, path);
    }

    /** Java knows years that PostgreSQL doesn't. */
    private static void requireYear(int year, String path) {
        require(year >= 1 && year <= 9999, path);
    }

    private static void require(boolean condition, String path) {
        if (!condition) {
            throw new InvalidValueException(path, "invalid");
        }
    }

    private static String at(String list, int index) {
        return list + "[" + index + "]";
    }
}
