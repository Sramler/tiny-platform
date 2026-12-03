package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.testsupport.OperationConfigurationFixture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Fixed security examples: a discoverable schema is neither a fact nor permission to execute. */
class ResourceAttributeExecutionBoundaryTest {
    @Test void missingObjectOwnershipStillBlocksFinalExecution() {
        // This domain test uses frozen configured operations, not identity-module ServiceLoader wiring.
        var operation = OperationConfigurationFixture.load().requireExecutionPoints(Set.of("platform-avatar.delete"));
        var registry = new OperationRegistry(List.of(operation));
        var now = Instant.parse("2026-10-23T00:00:00Z");
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
        var condition = new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")), new PolicyModel.Flag(true));
        var policy = new PolicyModel.Policy("avatar-owner", scope, operation.action(),
                operation.resourceType(), PolicyModel.Effect.ALLOW, condition, Set.of());
        var bundle = new PolicyBundle(1, List.of(policy), registry, Set.of(), List.of());
        var grant = new PolicyModel.Grant("grant", "source", "1481", scope,
                operation.action(), operation.resourceType(),
                new PolicyModel.Constant(true), now.minusSeconds(1), now.plusSeconds(60));
        var request = new PolicyModel.Request("1481", scope, scope, operation.action(),
                operation.resourceType(), true, Map.of(), now);
        var snapshot = new PbacExecutionService.Snapshot("avatar-7", request, List.of(grant), bundle,
                1, now, now.plusSeconds(60));
        var service = new PbacExecutionService(registry, ignored -> snapshot,
                Clock.fixed(now, ZoneOffset.UTC), ignored -> {}, Map.of());
        var mutations = new AtomicInteger();
        assertThrows(PbacExecutionService.AuthorizationRejected.class,
                () -> service.execute(new PbacExecutionService.Invocation("platform-avatar.delete", "avatar-7"),
                        mutations::incrementAndGet));
        assertEquals(0, mutations.get());
    }

    @Test void applicationRecencyKeysRemainDistinctFromTrustedProviderFacts() {
        assertEquals(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, "totpRecency"),
                (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")));
        assertEquals(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, "recentTotp"),
                (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")));
        assertEquals(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, "trustedTotpRecency"),
                TrustedRiskAttributes.TOTP);
        assertNotEquals((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), TrustedRiskAttributes.TOTP);
        assertNotEquals((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")), TrustedRiskAttributes.TOTP);
    }

    @Test void schemaProjectionCannotSupplyTrustedAuthenticationFacts() {
        var now = Instant.parse("2026-10-23T00:00:00Z");
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
        var request = new PolicyModel.Request("1481", scope, scope, "platform:avatar:read", "avatar", true,
                Map.of(TrustedRiskAttributes.TOTP, new PolicyModel.Text("RECENT")), now);
        var enriched = TrustedRiskFactsPip.enrich(request, now.plusSeconds(60), Set.of(TrustedRiskAttributes.TOTP));
        assertFalse(enriched.request().facts().containsKey(TrustedRiskAttributes.TOTP));
        var missing = new PolicyModel.Not(new PolicyModel.Equal(TrustedRiskAttributes.TOTP, new PolicyModel.Text("EXPIRED")));
        assertEquals(PolicyModel.Match.UNKNOWN, missing.evaluate(enriched.request().facts()));
    }

    @Test void operationSpecificSchemasAndTypesAreNotMerged() {
        var configuration = OperationConfigurationFixture.load();
        var mutation = configuration.requireExecutionPoints(Set.of("role-approval.approve"));
        var queue = configuration.requireExecutionPoints(Set.of("role-approval.detail", "role-approval.list"));
        // Resolve outside assertThrows: a missing module must not masquerade as type rejection.
        var avatar = configuration.requireExecutionPoints(Set.of("avatar.read"));
        assertEquals(AttributeSchema.Type.INTEGER, avatar.attributeSchema().attributes().get(
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "sizeBytes")));
        assertEquals(AttributeSchema.Type.FLAG, avatar.attributeSchema().attributes().get(
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownedBySubject")));
        assertTrue(mutation.attributeSchema().attributes().containsKey((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled"))));
        assertFalse(queue.attributeSchema().attributes().containsKey((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled"))));
        assertThrows(IllegalArgumentException.class, () -> avatar.attributeSchema().validateFacts(
                Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"sizeBytes")), new PolicyModel.Text("123"))));
        assertThrows(IllegalArgumentException.class, () -> avatar.attributeSchema().validateFacts(
                Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")), new PolicyModel.Text("true"))));
        assertThrows(IllegalArgumentException.class, () -> new AttributeSchema(
                Map.of(TrustedRiskAttributes.TOTP, AttributeSchema.Type.FLAG)));
    }
}
