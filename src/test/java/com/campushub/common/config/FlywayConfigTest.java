package com.campushub.common.config;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class FlywayConfigTest {

    @Test
    void startupMigratesWithoutRepairingHistory() {
        Flyway flyway = mock(Flyway.class);
        new FlywayConfig().flywayMigrationStrategy().migrate(flyway);
        verify(flyway).migrate();
        verifyNoMoreInteractions(flyway);
    }

    @Test
    void migrationFailureIsNotRepairedOrSuppressed() {
        Flyway flyway = mock(Flyway.class);
        when(flyway.migrate()).thenThrow(new IllegalStateException("Migration validation failed"));
        assertThrows(IllegalStateException.class,
                () -> new FlywayConfig().flywayMigrationStrategy().migrate(flyway));
        verify(flyway).migrate();
        verifyNoMoreInteractions(flyway);
    }
}
