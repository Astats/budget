package com.astats.budget;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class BudgetApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(BudgetApplication.class, args);
        // The `migrate` profile runs Flyway during startup and then has nothing left to do: exit with
        // Spring's exit code so a one-shot container/job reports success or failure.
        if (MigrateMode.isActive(context.getEnvironment())) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
