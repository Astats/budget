package com.astats.budget;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Postgres for integration tests and {@code bootTestRun}; Spring wires the datasource to it. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    /** The one place the test Postgres image is pinned (multi-arch index digest of postgres:18). */
    public static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(
                    "postgres:18@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1")
            .asCompatibleSubstituteFor("postgres");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }
}
