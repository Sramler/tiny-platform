package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

class NavigationAuthenticationPolicyTest {
    private static final Instant NOW=Instant.parse("2026-10-24T04:00:00Z");
    static class Transactions extends AbstractPlatformTransactionManager {
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus status){}
        protected void doRollback(DefaultTransactionStatus status){}
    }
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void policyWithoutStepUpAcceptsAuthenticatedNavigationWithoutTotp(){run(false,false,false);}
    @Test void rolePolicyRequiringTotpStillRejectsMissingFactor(){run(true,false,true);}
    @Test void delegationPolicyRequiringTotpStillRejectsMissingFactor(){run(false,true,true);}
    @Test void publishedExplicitDenyStillRejectsNavigation(){run(false,false,true,true);}
    private void run(boolean roleStepUp,boolean delegationStepUp,boolean rejected){run(roleStepUp,delegationStepUp,rejected,false);}
    @Test void unconfiguredNavigationCanCommitWhenAnUnrelatedRecentTotpExpiresDuringTheCommand(){run(false,false,false,false,true);}
    @Test void explicitRoleTotpPolicyStillRejectsCommitAfterItsFactExpires(){run(true,false,true,false,true);}
    private void run(boolean roleStepUp,boolean delegationStepUp,boolean rejected,boolean explicitDeny){run(roleStepUp,delegationStepUp,rejected,explicitDeny,false);}
    @SuppressWarnings("unchecked")
    private void run(boolean roleStepUp,boolean delegationStepUp,boolean rejected,boolean explicitDeny,boolean crossExpiry) {
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(1481L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        var clock=new MutableClock();
        java.util.Collection<? extends org.springframework.security.core.GrantedAuthority> factors=List.of();
        if(crossExpiry) {
            var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(1481,17,1,
                new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL,null),
                "FACTOR_TOTP",NOW.minusSeconds(299),new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
            factors=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof));
        }
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,factors));
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        Condition recent=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"));
        var policies=new ArrayList<Policy>();
        policies.add(new Policy("role",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.permissions.change")).action()),"managed-role",Effect.ALLOW,roleStepUp?recent:new Constant(true),Set.of()));
        policies.add(new Policy("delegate",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.permission.grant")).action()),"permission",Effect.ALLOW,delegationStepUp?recent:new Constant(true),Set.of()));
        if(explicitDeny)policies.add(new Policy("deny",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.permissions.change")).action()),"managed-role",Effect.DENY,new Constant(true),Set.of()));
        var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(13,policies,List.of()));
        var decisions=new ArrayList<PbacExecutionService.AuditRecord>();
        try(var templates=mockConstruction(JdbcTemplate.class,(jdbc,context)->{
            when(jdbc.queryForList(startsWith("SELECT id,CAST(enabled"),eq(1040L),isNull(),eq("PLATFORM")))
                .thenReturn(List.of(Map.of("id",1040L,"enabled",1,"builtin",1,"risk_level","HIGH","approval_mode","NONE")));
            when(jdbc.queryForList(startsWith("SELECT permission_id"),eq(Long.class),eq(1040L),eq(0L))).thenReturn(List.of(5L));
            when(jdbc.queryForList(startsWith("SELECT permission_code"),eq(5L),eq(0L)))
                .thenReturn(List.of(Map.of("permission_code","access:menu:read","enabled",1)));
        });var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(fence,context)->{
            when(fence.execute(eq(1481L),anyString(),any())).thenAnswer(call->{
                String action=call.getArgument(1);
                var grant=new PlatformRoleGrantReader.GrantView(4212,1040,5,action,NOW.minusSeconds(60),NOW.plusSeconds(600),1,"{\"kind\":\"constant\",\"value\":true}");
                return ((Function<JdbcPlatformRoleGrantFence.Sources,Object>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(grant),NOW,NOW.plusSeconds(600)));
            });
        })) {
            var service=new JdbcRolePermissionChanges(mock(DataSource.class),new Transactions(),releases,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),
                clock,ZoneOffset.UTC,Duration.ofMinutes(5),record->{decisions.add(record);if(crossExpiry && record.invocation().executionPoint().equals("role.permission.grant"))clock.now=NOW.plusSeconds(1);},ignored->fail("Navigation must not mutate business grants"));
            if(crossExpiry && rejected)assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.authorizeNavigation(1040,List.of(5L),List.of()));
            else if(rejected)assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.authorizeNavigation(1040,List.of(5L),List.of()));
            else assertDoesNotThrow(()->service.authorizeNavigation(1040,List.of(5L),List.of()));
            assertFalse(decisions.isEmpty());
            assertEquals(crossExpiry?Outcome.ALLOW:explicitDeny?Outcome.DENY:rejected?Outcome.NOT_APPLICABLE:Outcome.ALLOW,decisions.getLast().decision().outcome());
            for(var jdbc:templates.constructed())verify(jdbc,never()).update(anyString(),any(Object[].class));
        }
    }
    private static final class MutableClock extends Clock {
        private Instant now=NOW;
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return now;}
    }
}
