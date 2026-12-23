package com.astats.budget.shared;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;

/** Stores {@link Kind} as {@code income} / {@code expense}, the values the schema's CHECKs allow. */
@Converter(autoApply = true)
public class KindConverter implements AttributeConverter<Kind, String> {

    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable Kind kind) {
        return kind == null ? null : kind.apiValue();
    }

    @Override
    public @Nullable Kind convertToEntityAttribute(@Nullable String value) {
        return value == null ? null : Kind.fromApiValue(value);
    }
}
