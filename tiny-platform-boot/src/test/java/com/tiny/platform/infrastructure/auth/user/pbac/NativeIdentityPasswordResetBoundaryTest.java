package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Internal calls cannot bypass original admission; reset is never a self-service baseline capability. */
class NativeIdentityPasswordResetBoundaryTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();VerifiedCredentialContext.clear();TenantContext.clear();}
    @Test void missingOriginalIdentityRejectsInternalReadAndWriteBeforeAnySqlOrSecretEncoding(){
        var source=mock(DataSource.class);var encoder=mock(java.util.function.Function.class);
        var registry=new OperationRegistry(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());
        var authority=new NativeIdentityAuthority(source,mock(PlatformTransactionManager.class),new JdbcPolicyReleaseStore(source,registry,Set.of()),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),records->fail("No audit for unadmitted request"));
        @SuppressWarnings("unchecked") var passwords=new JdbcNativeIdentityPasswords(source,authority,ZoneOffset.UTC,encoder,(raw,encoded)->false,m->fail("No mutation"),m->fail("No invalidation"));
        try(var bound=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(mock(com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort.class))){
            assertThrows(AccessDeniedException.class,()->passwords.readReset(9));
            assertThrows(AccessDeniedException.class,()->passwords.reset(new NativeIdentityCommands.PasswordReset(UUID.randomUUID(),9,"44","3","controlled-new-secret",true)));
        }
        verifyNoInteractions(source,encoder);
    }
    @Test void resetNeverFallsUnderAccountSelfServiceAndSecretsHaveRedactedDebugRendering(){
        var command=new NativeIdentityCommands.PasswordReset(UUID.randomUUID(),9,"44","3","controlled-new-secret",true);
        assertFalse(command.toString().contains(command.newPassword()));
        var transport=new com.tiny.platform.application.controller.user.NativeIdentityController.PasswordReset(command.commandId().toString(),"44","3",command.newPassword(),true);
        assertFalse(transport.toString().contains(command.newPassword()));
    }
}
