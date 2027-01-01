package com.astats.budget.shared.web;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;

/**
 * Removes the messages of exceptions from spans before they leave the app, and the stack traces, which repeat them. A
 * message can quote the user's data: Jackson's contain the value that couldn't be read. The type of the exception stays.
 */
final class RedactingSpanExporter implements SpanExporter {

    private static final AttributeKey<String> MESSAGE = AttributeKey.stringKey("exception.message");
    private static final AttributeKey<String> STACK_TRACE = AttributeKey.stringKey("exception.stacktrace");

    private final SpanExporter delegate;

    RedactingSpanExporter(SpanExporter delegate) {
        this.delegate = delegate;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        return delegate.export(spans.stream().<SpanData>map(RedactedSpan::new).toList());
    }

    @Override
    public CompletableResultCode flush() {
        return delegate.flush();
    }

    @Override
    public CompletableResultCode shutdown() {
        return delegate.shutdown();
    }

    private static EventData redact(EventData event) {
        return EventData.create(
                event.getEpochNanos(),
                event.getName(),
                event.getAttributes().toBuilder()
                        .remove(MESSAGE)
                        .remove(STACK_TRACE)
                        .build(),
                event.getTotalAttributeCount());
    }

    private static final class RedactedSpan extends DelegatingSpanData {

        private final List<EventData> events;
        private final StatusData status;

        RedactedSpan(SpanData span) {
            super(span);
            this.events = List.copyOf(
                    span.getEvents().stream().map(RedactingSpanExporter::redact).toList());
            // Its description is the message again.
            this.status = StatusData.create(span.getStatus().getStatusCode(), "");
        }

        @Override
        public List<EventData> getEvents() {
            return events;
        }

        @Override
        public StatusData getStatus() {
            return status;
        }
    }
}
