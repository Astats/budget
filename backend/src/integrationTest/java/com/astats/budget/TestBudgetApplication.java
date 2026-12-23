package com.astats.budget;

import org.springframework.boot.SpringApplication;

/** Runs the app with Postgres and Keycloak in containers: {@code ./gradlew bootTestRun}. */
public class TestBudgetApplication {

    public static void main(String[] args) {
        SpringApplication.from(BudgetApplication::main)
                .with(TestcontainersConfiguration.class, BudgetKeycloak.Configuration.class)
                .withAdditionalProfiles("test")
                .run(args);
    }
}
