package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Existing dev data is only read/locked. No fixture insertion, schema change, or account mutation. */
class RoleAssignmentEffectsReadOnlyMySqlIT {
    @Test void currentInactiveSourcesStayInactiveAndConfirmationDoesNotChangeThem() {
        String database=System.getenv("DB_NAME"),password=System.getenv("DB_PASSWORD");
        if(!"tiny_web".equals(database)||password==null)throw new IllegalStateException("Explicit tiny_web dev DB environment required for read-only acceptance");
        var data=new DriverManagerDataSource("jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/"+database+"?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000",env("DB_USER","root"),password);
        var jdbc=new JdbcTemplate(data);jdbc.setQueryTimeout(5);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(data));tx.setTimeout(20);
        long bindings=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class),proofs=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_source_authorization",Long.class),assignments=jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment",Long.class);
        tx.executeWithoutResult(status->{
            long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE",Long.class);
            var release=new PolicyReleaseCodec().decode(jdbc.queryForObject("SELECT document FROM pbac_policy_release WHERE epoch=?",byte[].class,epoch));
            var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
            // Tenant 7 has no member for this recipient; refuse before role-source assessment.
            assertThrows(IllegalStateException.class,()->JdbcRoleAssignmentEffects.assess(jdbc,registry,release,1481,new Scope(ScopeKind.TENANT,"7"),List.of(1397L)));
            var platform=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,1481,new Scope(ScopeKind.PLATFORM,"platform"),List.of(1040L));
            assertEquals(8,platform.entries().stream().filter(e->e.roleId()==1040 && e.resourceType().equals("workflow-business-request") && e.status()==RoleAssignmentEffects.Status.UNACTIVATED).count());
            assertTrue(platform.canConfirm());
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(platform,null));
            assertDoesNotThrow(()->RoleAssignmentEffects.requireConfirmed(platform,platform.digest()));
            var repeated=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,1481,new Scope(ScopeKind.PLATFORM,"platform"),List.of(1040L));
            assertEquals(platform.digest(),repeated.digest());
            var other=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,3287,new Scope(ScopeKind.PLATFORM,"platform"),List.of(1040L));
            assertNotEquals(platform.digest(),other.digest());
            assertTrue(other.entries().stream().anyMatch(e->e.status()==RoleAssignmentEffects.Status.SUBJECT_EXCLUDED));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(other,platform.digest()));
            status.setRollbackOnly();
        });
        assertEquals(bindings,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class));
        assertEquals(proofs,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_source_authorization",Long.class));
        assertEquals(assignments,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment",Long.class));
    }
    private static String env(String name,String fallback){var value=System.getenv(name);return value==null?fallback:value;}
}
