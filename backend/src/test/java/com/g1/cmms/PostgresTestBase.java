package com.g1.cmms;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Always tests against real PostgreSQL 17 (never H2).
 * Uses Testcontainers when Docker is available (e.g., CI), or connects to a local PostgreSQL 17 instance
 * configured via G1_TEST_DB_URL when running in a Docker-less local environment.
 */
public abstract class PostgresTestBase {

    private static final boolean DOCKER_AVAILABLE = isDockerAvailable();
    private static volatile PostgreSQLContainer pgContainer;

    private static boolean isDockerAvailable() {
        if (System.getenv("G1_TEST_DB_URL") != null) {
            return false;
        }
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ex) {
            return false;
        }
    }

    private static synchronized PostgreSQLContainer getContainer() {
        if (pgContainer == null) {
            pgContainer = new PostgreSQLContainer("postgres:17-alpine")
                    .withDatabaseName("g1_test")
                    .withUsername("g1_owner")
                    .withPassword("g1_owner_pass");
            pgContainer.start();
        }
        return pgContainer;
    }

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        if (DOCKER_AVAILABLE) {
            PostgreSQLContainer c = getContainer();
            registry.add("spring.datasource.url", c::getJdbcUrl);
            registry.add("spring.datasource.username", c::getUsername);
            registry.add("spring.datasource.password", c::getPassword);
        } else {
            registry.add(
                    "spring.datasource.url",
                    () -> System.getenv().getOrDefault("G1_TEST_DB_URL", "jdbc:postgresql://localhost:5439/g1_test"));
            registry.add(
                    "spring.datasource.username", () -> System.getenv().getOrDefault("G1_TEST_DB_USER", "g1_owner"));
            registry.add(
                    "spring.datasource.password",
                    () -> System.getenv().getOrDefault("G1_TEST_DB_PASSWORD", "g1_owner_pass"));
        }
    }
}
