package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NumberingRulePolicyDeadlineTest {
    private static final Instant NOW=Instant.parse("2026-10-30T00:00:00Z"),UNTIL=NOW.plusSeconds(600);
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    @Test void interactiveRuleContextRetainsSourceLifetimeUnlessItsOwnPolicyRequiresTheRecentFact() throws Exception {
        var user=new SecurityUser(1481L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        var proof=new CredentialRealmProof(1481,17,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_TOTP",NOW.minusSeconds(299),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
        var authentication=UsernamePasswordAuthenticationToken.authenticated(user,null,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof)));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            for(boolean required:List.of(false,true)) {
                var clock=new MutableClock();
                var source=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);
                var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
                var releases=new JdbcPolicyReleaseStore(source,registry,Set.of(),manager);
                var transaction=new NumberingRuleTransaction(source,manager,releases,registry,clock,ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},mock(DelegationAuthority.class),mock(TrustedRiskFactsPort.class));
                String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf(("rule")) + "|" + String.valueOf(("read"))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),resource=(("rule").equals("audit")?"numbering-rule-audit":"numbering-rule");
                Condition condition=required?new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT")):new Constant(true);
                var grant=new Grant("g","s","1481",SCOPE,action,resource,condition,NOW.minusSeconds(1),UNTIL,new SourceAuthorization("activation",SCOPE,action,resource,List.of()));
                var current=NumberingRuleTransaction.class.getDeclaredMethod("current",long.class,Long.class,String.class,String.class,org.springframework.security.core.Authentication.class,PolicyRelease.class,Scope.class,List.class,Instant.class,Function.class);current.setAccessible(true);
                TransactionSynchronizationManager.initSynchronization();
                try {
                    Function<NumberingRuleTransaction.Context,Instant> result=context->context.until();
                    var until=current.invoke(transaction,1481L,null,"rule","read",authentication,new PolicyRelease(1,List.of(),List.of()),SCOPE,List.of(grant),UNTIL,result);
                    assertEquals(required?NOW.plusSeconds(1):UNTIL,until);
                    clock.now=NOW.plusSeconds(1);
                    for(var synchronization:TransactionSynchronizationManager.getSynchronizations()) {
                        if(required)assertThrows(org.springframework.security.access.AccessDeniedException.class,()->synchronization.beforeCommit(false));
                        else assertDoesNotThrow(()->synchronization.beforeCommit(false));
                    }
                } finally {TransactionSynchronizationManager.clearSynchronization();}
            }
        } finally {SecurityContextHolder.clearContext();}
    }
    private static final class MutableClock extends Clock {
        private Instant now=NOW;
        public ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(ZoneId zone){return this;} public Instant instant(){return now;}
    }
}
