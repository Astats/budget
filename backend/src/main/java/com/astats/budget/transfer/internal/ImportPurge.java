package com.astats.budget.transfer.internal;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Deletes uploads that nobody committed or discarded. Every instance of the app does it; that several do it at once
 * is harmless. Not part of the {@code migrate} process.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ImportPurge {

    private static final Logger log = LoggerFactory.getLogger(ImportPurge.class);

    private final ImportService imports;

    ImportPurge(ImportService imports) {
        this.imports = imports;
    }

    /** Has no current user, which is what row-level security requires here (V6__purge_expired_imports.sql). */
    @Scheduled(initialDelay = 5, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    void deleteExpired() {
        int deleted = imports.deleteExpired();
        if (deleted > 0) {
            log.info("Deleted {} expired imports", deleted);
        }
    }
}
