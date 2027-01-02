package com.astats.budget.shared.web;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.integration.Slf4jThreadLocalAccessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What Spring Boot doesn't do by itself for logs and traces (ADR 0023). */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {

    /** In place of Spring Boot's bean, so that no exporter gets a span that isn't redacted. */
    @Bean
    SpanExporters spanExporters(ObjectProvider<SpanExporter> exporters) {
        return SpanExporters.of(
                exporters.orderedStream().map(RedactingSpanExporter::new).toList());
    }

    /**
     * Exports are written by another thread. {@code spring.task.execution.propagate-context} takes the trace and
     * everything registered here along; this adds the request's and the user's id in the log.
     */
    @Bean
    InitializingBean logContextPropagation() {
        return () -> ContextRegistry.getInstance()
                .registerThreadLocalAccessor(
                        new Slf4jThreadLocalAccessor(RequestIdFilter.MDC_KEYS.toArray(String[]::new)));
    }
}
