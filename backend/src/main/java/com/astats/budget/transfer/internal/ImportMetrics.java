package com.astats.budget.transfer.internal;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Counts imports once their transaction is committed: one that is rolled back imported nothing. */
@Component
class ImportMetrics {

    private final MeterRegistry meters;
    private final Timer checks;
    private final Timer commits;
    private final Counter imported;
    private final Counter skipped;

    ImportMetrics(MeterRegistry meters) {
        this.meters = meters;
        this.checks = duration("check", meters);
        this.commits = duration("commit", meters);
        this.imported = rows("imported", meters);
        this.skipped = rows("skipped", meters);
    }

    Timer.Sample start() {
        return Timer.start(meters);
    }

    void checked(Timer.Sample start) {
        afterCommit(() -> start.stop(checks));
    }

    void committed(Timer.Sample start, ImportService.Result result) {
        afterCommit(() -> {
            start.stop(commits);
            imported.increment(result.imported());
            skipped.increment((double) result.skippedDuplicates() + result.skippedWithoutCategory());
        });
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private static Timer duration(String phase, MeterRegistry meters) {
        return Timer.builder("budget.import.duration")
                .description("Duration of successful CSV uploads (check) and imports (commit)")
                .tag("phase", phase)
                .register(meters);
    }

    private static Counter rows(String outcome, MeterRegistry meters) {
        return Counter.builder("budget.import.rows")
                .description("Valid rows of committed CSV imports")
                .tag("outcome", outcome)
                .register(meters);
    }
}
