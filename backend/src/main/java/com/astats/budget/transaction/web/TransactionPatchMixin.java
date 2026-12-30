package com.astats.budget.transaction.web;

import com.astats.api.model.TransactionPatch;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.jackson.JacksonMixin;

/**
 * Tells {@code "note": null} (remove it) from a patch without a note (keep it): the first becomes an empty
 * string, the second stays null. For every other property null is an error (shared.web.JsonConfiguration).
 */
@JacksonMixin(TransactionPatch.class)
interface TransactionPatchMixin {

    @JsonSetter(nulls = Nulls.AS_EMPTY)
    void setNote(@Nullable String note);
}
