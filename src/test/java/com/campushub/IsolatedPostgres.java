package com.campushub;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

public abstract class IsolatedPostgres {
    @DynamicPropertySource
    protected static void isolatedDatabase(DynamicPropertyRegistry properties) {
        String url = System.getenv("CAMPUSHUB_TEST_DB_URL");
        // Never fall back to DB_URL, developer data, or a remote production database.
        if (url == null || !url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/campushub_test")) {
            throw new IllegalStateException("CAMPUSHUB_TEST_DB_URL must point to a disposable local campushub_test database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> requiredEnvironment("CAMPUSHUB_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> requiredEnvironment("CAMPUSHUB_TEST_DB_PASSWORD"));
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be provided for the disposable test database");
        }
        return value;
    }
}
