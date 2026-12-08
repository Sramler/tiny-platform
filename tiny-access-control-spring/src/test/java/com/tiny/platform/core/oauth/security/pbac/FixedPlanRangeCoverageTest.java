package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver.SourceRange;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FixedPlanRangeCoverageTest {
    private final Scope scope = new Scope(ScopeKind.PLATFORM,"platform");
    private final Instant now = Instant.parse("2026-12-05T00:00:00Z");
    private final String action = "test:sample:create", resource = "sample";
    private final Condition product = equal(Namespace.RESOURCE,"productCode","RUN");
    private final SourceRange range = new SourceRange(action,new All(List.of(product,equal(Namespace.RESOURCE,"status","OK"))));
    private final Policy allow = new Policy("allow",scope,action,resource,Effect.ALLOW,new Constant(true),Set.of());

    @Test void sameProductIsProvableForEitherPrincipalButEachNeedsItsOwnActiveSource() {
        for (String actor : List.of("7","workload:demo-generator")) {
            var release = new PolicyRelease(1,List.of(allow),List.of());
            assertTrue(covers(actor,grant(actor,product),release));
            assertFalse(covers(actor,grant("other",product),release));
            assertFalse(covers(actor,grant(actor,equal(Namespace.RESOURCE,"productCode","OTHER")),release));
            assertFalse(JdbcDelegationCurrentAuthority.coversFixedRows(range,resource,scope,release,actor,List.of(),now));
            assertFalse(JdbcDelegationCurrentAuthority.coversFixedRows(range,resource,scope,release,actor,List.of(grant(actor,product)),now.plusSeconds(3600)));
        }
    }
    @Test void individualRowAndDynamicFactsRequireExhaustiveChecks() {
        for (var condition : List.of(equal(Namespace.RESOURCE,"id","10"),equal(Namespace.RESOURCE,"afterHash","abc"),
                equal(Namespace.ENVIRONMENT,"recentTotp","RECENT"))) {
            assertFalse(covers("7",grant("7",condition),new PolicyRelease(1,List.of(allow),List.of())));
        }
    }
    @Test void denyAndPlatformConstraintsCannotBeDischargedUsingOnlyTheFirstRow() {
        var deniedRow = equal(Namespace.RESOURCE,"id","100099");
        var deny = new Policy("deny",scope,action,resource,Effect.DENY,deniedRow,Set.of());
        assertFalse(covers("7",grant("7",product),new PolicyRelease(1,List.of(allow,deny),List.of())));
        var constraint = new PlatformConstraint("deny",action,resource,deniedRow);
        assertFalse(covers("7",grant("7",product),new PolicyRelease(1,List.of(allow),List.of(constraint))));
    }
    private boolean covers(String actor,Grant grant,PolicyRelease release) {
        return JdbcDelegationCurrentAuthority.coversFixedRows(range,resource,scope,release,actor,List.of(grant),now);
    }
    private Grant grant(String subject,Condition condition) {
        return new Grant("g","s",subject,scope,action,resource,condition,now.minusSeconds(1),now.plusSeconds(3600));
    }
    private static Equal equal(Namespace namespace,String name,String value) {
        return new Equal(new Attribute(namespace,name),new Text(value));
    }
}
