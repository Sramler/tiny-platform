package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exercises the same final PEP used by setup/activation/revocation, without changing credentials. */
class NativeTotpConfiguredVerificationTest {
    @AfterEach void clear(){TransactionSynchronizationManager.clearSynchronization();VerifiedCredentialContext.clear();}
    @ParameterizedTest
    @ValueSource(strings={"identity.self.totp.setup","identity.self.totp.activate","identity.self.totp.revoke",
        "identity.platform.self.totp.setup","identity.platform.self.totp.activate","identity.platform.self.totp.revoke"})
    void finalPepDelegatesVerificationAndDoesNotDemandLoginFactorRecency(String point){
        Instant now=Instant.parse("2026-11-01T00:00:00Z"),until=now.plusSeconds(600);
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String action=registry.requireExecutionPoints(Set.of(point)).action();
        boolean platform=point.contains("platform");
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
        var release=new PolicyRelease(1,List.of(),List.of());
        var grant=new PolicyModel.Grant("g","s","7",scope,action,"native-identity",new PolicyModel.Constant(true),now.minusSeconds(1),until,
            new PolicyModel.SourceAuthorization("proof",scope,action,"native-identity",List.of()));
        var admitted=mock(VerifiedCredentialContext.Snapshot.class);when(admitted.authorityUntil()).thenReturn(until);
        var authority=new NativeIdentityAuthority(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,
            Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{});
        var verification=mock(TrustedRiskFactsPort.class);
        when(verification.verifyOperation(any(),any())).thenReturn(until);
        TransactionSynchronizationManager.initSynchronization();
        try(var original=VerifiedCredentialContext.bind(admitted);var risk=TrustedRiskFactsPip.bind(verification)){
            var context=authority.new Context(7,platform?null:11L,platform?"PLATFORM":"TENANT",scope,release,release.compile(registry,Set.of()),List.of(grant),until);
            assertDoesNotThrow(()->context.decide(action,"7",Map.of()),"No recent login TOTP/password is required when verification accepts the configured policy");
            verify(verification,atLeastOnce()).verifyOperation(argThat(r->r.action().equals(action)),eq(until));
            var challenge=new IllegalStateException("Configured verification required");
            when(verification.verifyOperation(any(),any())).thenThrow(challenge);
            assertSame(challenge,assertThrows(IllegalStateException.class,()->context.decide(action,"7",Map.of())));
        }
    }
}
