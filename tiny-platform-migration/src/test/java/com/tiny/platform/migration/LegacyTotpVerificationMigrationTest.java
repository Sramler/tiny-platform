package com.tiny.platform.migration;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LegacyTotpVerificationMigrationTest {
    final Attribute recency=new Attribute(Namespace.ENVIRONMENT,"totpRecency");
    final Condition recent=new Equal(recency,new Text("RECENT"));
    final Condition subject=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481"));
    final Condition ordinary=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new Flag(false));
    @Test void removesOnlyLegacyPositiveRecencyPreservingScopeAndUnknownFacts() {
        var original=new All(List.of(subject,new All(List.of(ordinary,recent))));
        var cleaned=LegacyTotpVerificationMigration.strip(original);
        assertEquals(new All(List.of(subject,ordinary)),cleaned);
        assertEquals(Match.UNKNOWN,cleaned.evaluate(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481"))));
        assertEquals(Match.TRUE,cleaned.evaluate(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new Flag(false))));
        assertEquals(Match.FALSE,cleaned.evaluate(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new Flag(true))));
    }
    @Test void doesNotRewriteAmbiguousAnyNegationComparisonOrDeny() {
        for(var c:List.of(new Any(List.of(subject,recent)),new Not(recent),new Equal(recency,new Text("STALE"))))
            assertThrows(IllegalStateException.class,()->LegacyTotpVerificationMigration.strip(c));
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        var deny=new Policy("deny",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),Effect.DENY,recent,Set.of());
        assertThrows(IllegalArgumentException.class,()->new SourceAuthorization("old",scope,deny.action(),deny.resourceType(),List.of(deny)));
    }
    @Test void sourceEvidenceKeepsTargetsPolicyIdentityAndObligations() {
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        var policy=new Policy("old-policy",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),Effect.ALLOW,new All(List.of(subject,ordinary,recent)),Set.of("audit"));
        var original=new SourceAuthorization("old",scope,policy.action(),policy.resourceType(),List.of(policy));
        var cleaned=LegacyTotpVerificationMigration.transform(original);
        assertEquals(original.scope(),cleaned.scope());assertEquals(original.action(),cleaned.action());assertEquals(original.resourceType(),cleaned.resourceType());
        assertEquals("old-policy",cleaned.allowPolicies().getFirst().id());assertEquals(Set.of("audit"),cleaned.allowPolicies().getFirst().obligations());
        assertTrue(LegacyTotpVerificationMigration.references(original.allowPolicies().getFirst().condition()));
        assertFalse(LegacyTotpVerificationMigration.references(cleaned.allowPolicies().getFirst().condition()));
    }
    @Test void independentReviewAndRevokeConstraintsSurviveUnchanged() {
        var independent=PlatformGovernanceReviewConditions.write();
        assertSame(independent,LegacyTotpVerificationMigration.strip(independent));
        assertFalse(LegacyTotpVerificationMigration.references(independent));
    }
    @Test void newAuthorizationPredicatesCannotReintroduceRecencyThroughNestedOperators() {
        for(var c:List.of(recent,new Any(List.of(new Not(recent),subject)),new Same(recency,(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")))))
            assertThrows(IllegalArgumentException.class,()->OperationVerification.requireResourceConfiguration(c));
        assertDoesNotThrow(()->OperationVerification.requireResourceConfiguration(new All(List.of(subject,ordinary))));
    }
}
