package com.astats.budget;

import org.springframework.core.env.Environment;

/** Whether the app runs as the one-shot schema migration process (profile {@code migrate}). */
final class MigrateMode {

    static final String PROFILE = "migrate";

    private MigrateMode() {}

    static boolean isActive(Environment environment) {
        return environment.matchesProfiles(PROFILE);
    }
}
