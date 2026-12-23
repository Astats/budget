package com.astats.budget;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.utility.MountableFile;

/** Keycloak with the same image and realm as Compose: users alice and bob, client budget-web. */
public final class BudgetKeycloak extends KeycloakContainer {

    private static final String IMAGE = "quay.io/keycloak/keycloak:26.8.3"
            + "@sha256:d4b6ba7b426d96b94d4b47d631d6eaa435c86a4857785491522aec92c51bc222";

    public BudgetKeycloak() {
        super(IMAGE);
        withCopyFileToContainer(
                MountableFile.forHostPath("../infra/docker/keycloak/realm-budget.json", 0644),
                "/opt/keycloak/data/import/realm-budget.json");
        // Placeholders in the realm file. The secret is the one in application-test.yaml.
        withEnv("OIDC_CLIENT_SECRET", "budget-web-dev-only-secret");
        withEnv("DEV_USER_ALICE_PASSWORD", password("alice"));
        withEnv("DEV_USER_BOB_PASSWORD", password("bob"));
    }

    public static String password(String username) {
        return username + "-dev-only";
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuration {

        @Bean
        BudgetKeycloak keycloakContainer() {
            return new BudgetKeycloak();
        }

        @Bean
        DynamicPropertyRegistrar oidcProperties(BudgetKeycloak keycloak) {
            return registry -> registry.add("budget.oidc.issuer-uri", () -> keycloak.getIssuerUrl("budget"));
        }
    }
}
