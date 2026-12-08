package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class JdbcSourceAuthorizationStoreTest {
    private final Scope scope=new Scope(ScopeKind.TENANT,"42");
    @Test void templateActivationPreservesReviewedConditionAndObligation() {
        var jdbc=new CapturingJdbc();
        var rule=new Policy("template-read",scope,"access:role:view","managed-role",Effect.ALLOW,new Constant(false),Set.of("audit"));
        JdbcSourceAuthorizationStore.activateInherited(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7,scope,rule.action(),rule.resourceType(),List.of(rule),"template:9:2:sha:7",4,LocalDateTime.of(2026,1,1,0,0));
        assertEquals(2,jdbc.writes.size());
        var document=(String)jdbc.writes.getFirst()[10];
        var authorization=new PolicyReleaseCodec().decodeSourceAuthorization(document.getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(rule),authorization.allowPolicies());
        assertEquals(scope,authorization.scope());
        assertArrayEquals(jdbc.writes.get(0),jdbc.writes.get(1));
    }
    @Test void emptyOrDifferentTargetCannotBecomeUnrestrictedTemplateSource() {
        var jdbc=new CapturingJdbc();
        assertThrows(IllegalArgumentException.class,()->JdbcSourceAuthorizationStore.activateInherited(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7,scope,"access:role:view","managed-role",List.of(),"test",4,LocalDateTime.now()));
        var other=new Policy("other",scope,"access:role:edit","managed-role",Effect.ALLOW,new Constant(true),Set.of());
        assertThrows(IllegalArgumentException.class,()->JdbcSourceAuthorizationStore.activateInherited(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7,scope,"access:role:view","managed-role",List.of(other),"test",4,LocalDateTime.now()));
        assertTrue(jdbc.writes.isEmpty());
    }
    private static final class CapturingJdbc extends JdbcTemplate {
        final List<Object[]> writes=new ArrayList<>();
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args) {
            return List.of(Map.of("condition_document","{}","revision",0L,"binding_generation",1L,"condition_generation",1L));
        }
        @Override public int update(String sql,Object...args) {writes.add(args.clone());return 1;}
    }
}
