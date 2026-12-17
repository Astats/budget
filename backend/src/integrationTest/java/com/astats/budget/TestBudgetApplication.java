package com.astats.budget;

import org.springframework.boot.SpringApplication;

/** Runs the app against a Testcontainers Postgres: {@code ./gradlew bootTestRun}. */
public class TestBudgetApplication {

    public static void main(String[] args) {
        SpringApplication.from(BudgetApplication::main)
                .with(TestcontainersConfiguration.class)
                .withAdditionalProfiles("test")
                .run(args);
    }
}
