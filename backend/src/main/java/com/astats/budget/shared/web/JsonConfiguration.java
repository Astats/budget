package com.astats.budget.shared.web;

import com.fasterxml.jackson.annotation.Nulls;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class JsonConfiguration {

    /**
     * The contract has no nullable types, so an explicit null is an error. Otherwise a merge patch with
     * {@code "name": null} would look like one without a name and be ignored silently.
     */
    @Bean
    JsonMapperBuilderCustomizer rejectNulls() {
        return builder -> builder.changeDefaultNullHandling(
                setter -> setter.withValueNulls(Nulls.FAIL).withContentNulls(Nulls.FAIL));
    }
}
