package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class NativeAvatarPreviewEvidenceTest {
    private static final Instant NOW=Instant.parse("2026-10-15T09:00:00Z");
    private static final Set<String> WRITE=Set.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-avatar.read")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-avatar.write")).action()));
    private VerifiedCredentialContext.Snapshot snapshot(long generation, long idleSeconds) {
        var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH);
        var proof=new CredentialRealmProof(7,11,generation,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",NOW.minusSeconds(30),origin);
        return new VerifiedCredentialContext.Snapshot(7,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,NOW.plusSeconds(3600),NOW.plusSeconds(idleSeconds),List.of(proof),VerifiedCredentialContext.Kind.REQUEST);
    }
    private AccountBaselineSnapshot baseline(Set<String> actions) {
        return new AccountBaselineSnapshot("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM,1,"a".repeat(64),true,
            actions.stream().map(action->new AccountBaselineSnapshot.Rule(action,"scoped-user-avatar",new PolicyModel.Constant(true))).toList());
    }
    private String digest(VerifiedCredentialContext.Snapshot original, Set<String> actions, Instant evaluatedAt) {
        var authority=new NativeAvatarAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),mock(OperationRegistry.class),Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},(request,until)->until);
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        TransactionSynchronizationManager.initSynchronization();
        try(var ignored=VerifiedCredentialContext.bind(original)) {
            var context=authority.new Context(7,null,"PLATFORM",scope,null,null,baseline(actions).grants(7,scope,actions,evaluatedAt,original.authorityUntil()),original.authorityUntil());
            context.accountSelfService=true;
            return NativeAvatarPreviewEvidence.digest(context,new ObjectMapper());
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }
    @Test void slidingSessionDeadlineAndEvaluationTimeDoNotChangeConfirmationIdentity() {
        assertEquals(digest(snapshot(1,600),WRITE,NOW),digest(snapshot(1,610),WRITE,NOW.plusSeconds(10)));
    }
    @Test void credentialReplacementOrDifferentCommandCannotReuseConfirmation() {
        var expected=digest(snapshot(1,600),WRITE,NOW);
        assertNotEquals(expected,digest(snapshot(2,600),WRITE,NOW));
        assertNotEquals(expected,digest(snapshot(1,600),Set.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-avatar.read")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-avatar.delete")).action())),NOW));
    }
}
