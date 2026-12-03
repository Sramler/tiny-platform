package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.ExampleDatabase;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatasetIdentityTest {
    @Test
    void rejectsUnsafeOrUnscopedFixtureKeys() {
        assertThrows(IllegalArgumentException.class, () -> new DatasetIdentity(0L, "e2e_unload_12345678"));
        assertThrows(IllegalArgumentException.class, () -> new DatasetIdentity(1L, "production"));
        assertThrows(IllegalArgumentException.class, () -> new DatasetIdentity(1L, "e2e_unload_../secret"));
        assertEquals("e2e_unload_12345678", new DatasetIdentity(null, "e2e_unload_12345678").key());
    }

    @Test
    void refusesPlatformDatabaseAndRootCredentials() {
        assertThrows(IllegalArgumentException.class, () -> ExampleDatabase.connect("jdbc:mysql://mysql/tiny_web", "test", "secret"));
        assertThrows(IllegalArgumentException.class, () -> ExampleDatabase.connect("jdbc:mysql://mysql/tiny_scheduling_example", "root", "secret"));
    }
}
