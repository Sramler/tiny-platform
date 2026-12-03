package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.*;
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

class NativeIdentityDeletionBoundaryTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();VerifiedCredentialContext.clear();TenantContext.clear();}
    @Test void deletionWithoutOriginalIdentityCannotTouchDatabaseOrInvalidateAnything(){
        var source=mock(DataSource.class);
        var registry=new OperationRegistry(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());
        var authority=new NativeIdentityAuthority(source,mock(PlatformTransactionManager.class),new JdbcPolicyReleaseStore(source,registry,Set.of()),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),records->fail("Unadmitted request"));
        var globals=new JdbcNativeGlobalIdentities(source,authority,m->fail("No mutation"),(target,actor)->fail("No invalidation"));
        try(var bound=TrustedRiskFactsPip.bind(mock(TrustedRiskFactsPort.class))){
            assertThrows(AccessDeniedException.class,()->globals.delete(new NativeIdentityCommands.GlobalDelete(UUID.randomUUID(),9,"1")));
        }
        verifyNoInteractions(source);
    }
    @Test void builtinAndSelfAreProtectedRegardlessOfAccountEnabledState(){
        var definition=new NativeIdentityCommands.Definition("example","EXAMPLE",false,false,false,false);
        assertThrows(AccessDeniedException.class,()->JdbcNativeGlobalIdentities.requireDeletableTarget(new NativeIdentityCommands.GlobalView("9","1",definition,true),8));
        assertThrows(AccessDeniedException.class,()->JdbcNativeGlobalIdentities.requireDeletableTarget(new NativeIdentityCommands.GlobalView("9","1",definition,false),9));
        assertDoesNotThrow(()->JdbcNativeGlobalIdentities.requireDeletableTarget(new NativeIdentityCommands.GlobalView("9","1",definition,false),8));
    }
}
