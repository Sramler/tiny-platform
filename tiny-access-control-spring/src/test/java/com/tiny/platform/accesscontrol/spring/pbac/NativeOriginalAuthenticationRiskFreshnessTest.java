package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort.SubjectBinding;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.OriginalCredentialTransactionFence;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeOriginalAuthenticationRiskFreshnessTest {
    @Test void configuredBudgetsProduceSeparateFactsFromUnchangedOriginalTimes() {
        Instant now=Instant.parse("2026-10-24T00:00:00Z");
        var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH);
        var realm=new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null);
        var password=new CredentialRealmProof(1481,1,1,realm,"FACTOR_PASSWORD",now.minusSeconds(599),origin);
        var totp=new CredentialRealmProof(1481,2,1,realm,"FACTOR_TOTP",now.minusSeconds(59),origin);
        var original=new VerifiedCredentialContext.Snapshot(1481,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,
                now.plusSeconds(1800),now.plusSeconds(1800),List.of(password,totp),VerifiedCredentialContext.Kind.REQUEST);
        var fence=mock(OriginalCredentialTransactionFence.class);
        var policy=new AuthenticationFreshnessPolicy(Duration.ofMinutes(10),Duration.ofMinutes(1));
        var subject=new SubjectBinding("1481",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"));
        try(var ignored=VerifiedCredentialContext.bind(original)) {
            var first=new NativeOriginalAuthenticationRiskProvider(policy,fence,Clock.fixed(now,ZoneOffset.UTC)).capture(subject);
            assertEquals(new PolicyModel.Text("RECENT"),first.facts().get(TrustedRiskAttributes.AUTHENTICATION));
            assertEquals(new PolicyModel.Text("RECENT"),first.facts().get(TrustedRiskAttributes.TOTP));
            assertEquals(now.plusSeconds(1),first.futureTransitions().get(TrustedRiskAttributes.AUTHENTICATION));
            assertEquals(now.plusSeconds(1),first.futureTransitions().get(TrustedRiskAttributes.TOTP));
            var expired=new NativeOriginalAuthenticationRiskProvider(policy,fence,Clock.fixed(now.plusSeconds(1),ZoneOffset.UTC)).capture(subject);
            assertEquals(new PolicyModel.Text("EXPIRED"),expired.facts().get(TrustedRiskAttributes.AUTHENTICATION));
            assertEquals(new PolicyModel.Text("EXPIRED"),expired.facts().get(TrustedRiskAttributes.TOTP));
            assertEquals(now.minusSeconds(59),original.originalFactors().get(1).verifiedAt());
        }
        verify(fence,times(2)).lockOriginal(original);
    }
}
