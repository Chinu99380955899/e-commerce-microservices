package com.auramart.catalog;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Starts a throwaway PostgreSQL, Redis and S3 server in Docker for tests. @ServiceConnection points the
 * app's DataSource and Redis client at them; S3 has no service connection, so its endpoint and keys are
 * registered as properties. Tests never touch the local compose containers.
 * The same images as infra/docker-compose.yml, so pg_trgm, pgvector, Redis and S3 behave like dev.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String S3_ACCESS_KEY = "test-access";
    public static final String S3_SECRET_KEY = "test-secret";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17")
                .asCompatibleSubstituteFor("postgres"));
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        return new GenericContainer<>(DockerImageName.parse("redis:7.4")).withExposedPorts(6379);
    }

    /** SeaweedFS with one admin identity: every request must be signed, like real S3. */
    @Bean
    GenericContainer<?> s3() {
        return new GenericContainer<>(DockerImageName.parse("chrislusf/seaweedfs:4.52"))
                .withCommand("server", "-dir=/data", "-s3")
                .withEnv("AWS_ACCESS_KEY_ID", S3_ACCESS_KEY)
                .withEnv("AWS_SECRET_ACCESS_KEY", S3_SECRET_KEY)
                .withExtraHost("telemetry.seaweedfs.com", "127.0.0.1")   // nothing leaves the container
                .withExposedPorts(8333)
                .waitingFor(Wait.forHttp("/healthz").forPort(8333));
    }

    @Bean
    DynamicPropertyRegistrar s3Properties(GenericContainer<?> s3) {
        return registry -> {
            registry.add("catalog.images.endpoint", () -> "http://" + s3.getHost() + ":" + s3.getMappedPort(8333));
            registry.add("catalog.images.access-key", () -> S3_ACCESS_KEY);
            registry.add("catalog.images.secret-key", () -> S3_SECRET_KEY);
            registry.add("catalog.images.create-bucket-if-missing", () -> "true");
        };
    }
}
