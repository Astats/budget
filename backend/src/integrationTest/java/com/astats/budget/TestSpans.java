package com.astats.budget;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Keeps finished spans in memory. Needs {@code management.tracing.sampling.probability=1}. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSpans {

    @Bean
    InMemorySpanExporter spanExporter() {
        return InMemorySpanExporter.create();
    }

    /** In place of Spring Boot's, which waits for 5 s. Takes the application's exporters, with what they remove. */
    @Bean
    BatchSpanProcessor quickSpanProcessor(SpanExporters exporters) {
        return BatchSpanProcessor.builder(SpanExporter.composite(exporters.list()))
                .setScheduleDelay(Duration.ofMillis(10))
                .build();
    }

    /** Forgets all spans, also those that are still on their way. */
    public static void reset(BatchSpanProcessor processor, InMemorySpanExporter exporter) {
        flush(processor);
        exporter.reset();
    }

    public static void flush(BatchSpanProcessor processor) {
        processor.forceFlush().join(5, TimeUnit.SECONDS);
    }

    /** The server's span ends just after the client has its answer, so a test may have to wait for it. */
    public static SpanData await(InMemorySpanExporter exporter, Predicate<SpanData> wanted) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            List<SpanData> found =
                    exporter.getFinishedSpanItems().stream().filter(wanted).toList();
            if (!found.isEmpty()) {
                return found.getFirst();
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("no such span among "
                + exporter.getFinishedSpanItems().stream()
                        .map(SpanData::getName)
                        .toList());
    }
}
