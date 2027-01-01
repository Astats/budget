package com.astats.budget;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.logback.StructuredLogEncoder;

/**
 * Everything that is logged until it is closed, as production writes it. Not taken from the console: the first Spring
 * context of a JVM decides on its format for all others.
 */
final class TestLog extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final StructuredLogEncoder encoder = new StructuredLogEncoder();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    static TestLog open() {
        var log = new TestLog();
        log.setContext(log.root.getLoggerContext());
        log.encoder.setContext(log.root.getLoggerContext());
        log.encoder.setFormat("ecs");
        log.encoder.start();
        log.start();
        log.root.addAppender(log);
        return log;
    }

    @Override
    protected void append(ILoggingEvent event) {
        lines.add(new String(encoder.encode(event), StandardCharsets.UTF_8));
    }

    String all() {
        return String.join("", lines);
    }

    List<String> linesWith(String text) {
        return lines.stream().filter(line -> line.contains(text)).toList();
    }

    /** The line about a request is written just after the client has its answer. */
    String awaitRequest(String text) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            for (String line : linesWith(text)) {
                if (line.contains("RequestLogFilter")) {
                    return line;
                }
            }
            Thread.onSpinWait();
        }
        throw new AssertionError(
                "no line about a request with " + text + " in " + lines.stream().collect(Collectors.joining()));
    }

    @Override
    public void close() {
        root.detachAppender(this);
        stop();
        encoder.stop();
    }
}
