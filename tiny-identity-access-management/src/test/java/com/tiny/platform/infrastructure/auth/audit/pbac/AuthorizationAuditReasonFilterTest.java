package com.tiny.platform.infrastructure.auth.audit.pbac;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationAuditReasonFilterTest {
    @Test void reasonIsBoundLiterallyAndCannotReplaceExistingScopeOrPolicyConditions() {
        String original="a.policy_tenant_id=:tenant AND a.module=:allowedModule AND a.actor_user_id=:actor";
        var sql=new StringBuilder(original);var parameters=new HashMap<String,Object>(Map.of("tenant",7L,"allowedModule","workflow-content","actor",3289L));
        String value="SOURCE_PRECONDITION_REJECTED' OR 1=1 --";
        JdbcAuthorizationAuditQueries.addReasonFilter(sql,parameters,value);
        assertTrue(sql.toString().startsWith(original+" AND ("));assertTrue(sql.toString().endsWith(")"));
        assertFalse(sql.toString().contains(value));assertEquals(value,parameters.get("reason"));
        assertEquals(7L,parameters.get("tenant"));assertEquals("workflow-content",parameters.get("allowedModule"));assertEquals(3289L,parameters.get("actor"));
        assertTrue(sql.toString().contains("a.result_reason=:reason OR CASE WHEN JSON_VALID(a.event_detail)"));
        assertTrue(sql.toString().contains("ELSE NULL END=:reason"));
    }

    @Test void emptyReasonPreservesTheOriginalQueryAndParameters() {
        for(String value:new String[]{null,""," \t "}){
            var sql=new StringBuilder("a.tenant_id=:tenant");var parameters=new HashMap<String,Object>(Map.of("tenant",7L));
            JdbcAuthorizationAuditQueries.addReasonFilter(sql,parameters,value);
            assertEquals("a.tenant_id=:tenant",sql.toString());assertEquals(Map.of("tenant",7L),parameters);
        }
    }

    @Test void reasonUsesTheExistingBoundedFilterContract() {
        var sql=new StringBuilder("TRUE");var parameters=new HashMap<String,Object>();
        JdbcAuthorizationAuditQueries.addReasonFilter(sql,parameters,"  SOURCE_PRECONDITION_REJECTED  ");
        assertEquals("SOURCE_PRECONDITION_REJECTED",parameters.get("reason"));
        assertThrows(IllegalArgumentException.class,()->JdbcAuthorizationAuditQueries.addReasonFilter(new StringBuilder("TRUE"),new HashMap<>(),"x".repeat(513)));
    }
}
