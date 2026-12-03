package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class FrozenOperationConfigurationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Test void frozenInputRetainsEveryExecutionPointAndTypedAttribute() {
        var registry = FrozenOperationConfiguration.registry();
        assertEquals(411, registry.operations().size());
        assertEquals(520, registry.operations().stream().mapToLong(o -> o.executionPoints().size()).sum());
        var avatar = registry.requireExecutionPoint("platform-avatar.read");
        assertEquals("platform:user:avatar:read", avatar.action());
        assertEquals("scoped-user-avatar", avatar.resourceType());
        assertEquals(AttributeSchema.Type.FLAG, avatar.attributeSchema().attributes().get(
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")));
        assertThrows(IllegalArgumentException.class, () -> registry.requireExecutionPoint("not.registered"));
        assertEquals(64, FrozenOperationConfiguration.digest(registry).length());
        assertFalse(registry.allowsTenantTemplate("platform:user:avatar:read"));
        assertTrue(registry.allowsTenantTemplate("system:user:avatar:read"));
    }
    @Test void duplicateFrozenActionsFailRatherThanMerging() throws Exception {
        try(var input=getClass().getClassLoader().getResourceAsStream(FrozenOperationConfiguration.RESOURCE)) {
            var first=JSON.readTree(input).path("operations").get(0);
            var duplicate=JSON.readTree("{\"schemaVersion\":1,\"operations\":["+first+","+first+"]}");
            assertThrows(IllegalArgumentException.class,()->FrozenOperationConfiguration.decode(duplicate));
        }
    }
    @Test void accountBaselineSeedsRetainConditionsAndDistinctSourceFamilies() throws Exception {
        var registry=FrozenOperationConfiguration.registry();
        try(var input=getClass().getClassLoader().getResourceAsStream("db/migration/account-baseline-v1.json")) {
            var groups=JSON.readTree(input); assertEquals(4,groups.size()); int count=0;
            for(var group:groups) for(var rule:group.path("rules")) {
                String action=rule.path("action").asText();
                if(group.path("family").asText().equals("SELF_SERVICE")) {
                    assertFalse(Set.of("platform:identity:delete","platform:identity:update","platform:identity:password:reset","system:user:credential:replace","system:self:password:change","platform:self:password:change").contains(action));
                    assertTrue(action.contains(":self:") || action.endsWith(":user:avatar:read"));
                } else assertTrue(Set.of("navigation:menu:read","navigation:ui-action:read").contains(action));
                var operation=registry.requireAction(rule.path("action").asText());
                assertEquals(operation.resourceType(),rule.path("resourceType").asText());
                var condition=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec()
                        .decodeCondition(rule.path("conditionDocument").asText().getBytes(StandardCharsets.UTF_8));
                operation.attributeSchema().validate(condition); count++;
            }
            assertEquals(24,count);
        }
    }
}
