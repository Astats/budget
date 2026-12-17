package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MigrateModeTest {

    @Test
    void activeOnlyWithTheMigrateProfile() {
        MockEnvironment environment = new MockEnvironment();
        assertThat(MigrateMode.isActive(environment)).isFalse();

        environment.setActiveProfiles("local");
        assertThat(MigrateMode.isActive(environment)).isFalse();

        environment.setActiveProfiles("local", "migrate");
        assertThat(MigrateMode.isActive(environment)).isTrue();
    }
}
