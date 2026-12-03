package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeIdentityVerificationBindingTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"identity.global.update","identity.self.totp.setup","identity.self.totp.activate","identity.self.totp.revoke","identity.platform.self.totp.setup","identity.platform.self.totp.activate","identity.platform.self.totp.revoke"})
    void directInvocationCannotSilentlySkipConfiguredOperationVerification(String executionPoint) {
        var manager=mock(PlatformTransactionManager.class);
        var releases=mock(JdbcPolicyReleaseStore.class);
        var authority=new NativeIdentityAuthority(mock(DataSource.class),manager,releases,mock(OperationRegistry.class),
            Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{});
        var entered=new AtomicBoolean();
        var rejected=assertThrows(IllegalStateException.class,()->authority.execute(Set.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of(executionPoint)).action())),context->{entered.set(true);return true;}));
        assertEquals("Trusted operation verification provider required by command adapter",rejected.getMessage());
        assertFalse(entered.get());
        verifyNoInteractions(manager,releases);
    }
}
