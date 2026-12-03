package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.service.RolePermissionChanges;
import java.time.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GrantConditionVerificationBindingTest {
    @Test void singleAndBatchCommandsRequireTrustedVerificationProviderBeforeOpeningTransaction() {
        var manager = mock(PlatformTransactionManager.class);
        var releases = mock(JdbcPolicyReleaseStore.class);
        var commands = new JdbcGrantConditionCommands(mock(DataSource.class), manager, releases,
            mock(OperationRegistry.class), mock(RolePermissionChanges.class),
            Clock.fixed(Instant.parse("2026-10-26T00:00:00Z"), ZoneOffset.UTC), ZoneOffset.UTC,
            Duration.ofMinutes(5), ignored -> {}, ignored -> {});
        assertEquals("Trusted operation verification provider required by command adapter",
            assertThrows(IllegalStateException.class, () -> commands.write(1040, 20636, null)).getMessage());
        assertEquals("Trusted operation verification provider required by command adapter",
            assertThrows(IllegalStateException.class, () -> commands.writeBatch(1040, null)).getMessage());
        verifyNoInteractions(manager, releases);
    }
}
