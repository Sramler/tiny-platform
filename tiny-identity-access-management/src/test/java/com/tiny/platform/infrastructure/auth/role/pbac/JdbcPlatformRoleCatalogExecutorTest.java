package com.tiny.platform.infrastructure.auth.role.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Cheap admission checks; real source, policy and SQL cases live in PlatformApprovalPbacExecutionMySqlIT. */
class JdbcPlatformRoleCatalogExecutorTest {
    @Test void invalidRequestCannotReachStorage() {
        var source=mock(javax.sql.DataSource.class);
        var service=new JdbcPlatformRoleCatalogExecutor(source,mock(org.springframework.transaction.PlatformTransactionManager.class),
            mock(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore.class),
            mock(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.class),
            ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-role-catalog.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),java.time.Clock.systemUTC(),r->{});
        assertThrows(IllegalArgumentException.class,()->service.findOptions(null,501));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.findOptions(null,20));
        verifyNoInteractions(source);
    }
}
