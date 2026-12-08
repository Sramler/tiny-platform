package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import java.util.*;
import org.junit.jupiter.api.Test;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import static org.junit.jupiter.api.Assertions.*;

class JdbcNavigationBusinessRequirementsTest {
    @Test void sameActionDeduplicatesButPreservesApiNegationsAndConditions() {
        var own=List.of(new Requirement(0,7,false,"bounded-condition"));
        var result=resolve(own,List.of(edge("CURRENT_ACTION","EXECUTE","order:update")),List.of(new Requirement(0,9,true)));
        assertEquals("",result.issue());assertEquals(List.of(7L),result.ownPermissionIds());assertTrue(result.independentPermissionIds().isEmpty());
        assertTrue(result.requirements().contains(new Requirement(0,7,false,"bounded-condition")));
        assertTrue(result.requirements().contains(new Requirement(0,9,true)));assertEquals(2,result.requirements().size());
    }
    @Test void currentActionRejectsAlternativeThatDoesNotRequireIt() {
        var result=resolve(List.of(new Requirement(0,7,false),new Requirement(1,8,false)),List.of(edge("CURRENT_ACTION","EXECUTE","order:update")),List.of());
        assertTrue(result.issue().contains("每组"));
    }
    @Test void selectedResumeDoesNotRequireAlternativePauseOrTerminateGrants() {
        var selected=edge("CURRENT_ACTION","EXECUTE","control:resume");
        selected.put("action","control:resume");selected.put("selected_execution_point","platform.control.resume");selected.put("execution_point","platform.control.resume");
        var result=resolve(List.of(new Requirement(0,7,false,"resume-scope")),List.of(selected),
            List.of(new Requirement(0,8,false),new Requirement(1,7,false),new Requirement(2,9,false)));
        assertEquals("",result.issue());assertEquals(List.of(new Requirement(0,7,false,"resume-scope")),result.requirements());
        assertTrue(result.independentPermissionIds().isEmpty(),"Shared API alternatives must not become extra grants");
    }
    @Test void selectedCommandPreservesRealPrerequisitesAndNegativeSupplementalRequirements() {
        var selected=edge("CURRENT_ACTION","EXECUTE","order:update");
        var result=resolve(List.of(new Requirement(0,7,false)),List.of(selected),List.of(
            new Requirement(0,8,false),new Requirement(1,7,false),new Requirement(1,10,false),new Requirement(1,11,true)));
        assertFalse(result.requirements().isEmpty());
        assertTrue(result.requirements().stream().anyMatch(r->r.permissionId()==11&&r.negated()));
        assertEquals(List.of(8L,10L),result.independentPermissionIds());
    }
    @Test void independentActionRemainsARequiredCapabilityAndReadDoesNotBecomeEdit() {
        var row=edge("INDEPENDENT_ACTION","AUXILIARY_READ","order:update");
        var result=resolve(List.of(new Requirement(0,8,false)),List.of(row),List.of(new Requirement(0,10,false)));
        assertEquals("",result.issue());assertEquals(List.of(7L,10L),result.independentPermissionIds());
        assertEquals(Set.of(7L,8L,10L),result.requirements().stream().map(Requirement::permissionId).collect(java.util.stream.Collectors.toSet()));
        row.put("business_action","order:read");assertFalse(resolve(List.of(new Requirement(0,8,false)),List.of(row),List.of()).issue().isEmpty());
    }
    @Test void legacyDoesNotInventPurposeOrDropItsOriginalClosure() {
        var result=resolve(List.of(),List.of(edge("INDEPENDENT_ACTION","LEGACY","order:update")),List.of(new Requirement(0,9,true)));
        assertEquals("",result.issue());assertEquals(2,result.requirements().size());
        var row=edge("INDEPENDENT_ACTION","LEGACY",null);
        assertFalse(resolve(List.of(),List.of(row),List.of()).issue().isEmpty());
    }
    @Test void metadataAndSupplementalRulesChangeTheRevision() {
        var before=resolve(List.of(new Requirement(0,7,false)),List.of(edge("CURRENT_ACTION","EXECUTE","order:update")),List.of());
        var after=resolve(List.of(new Requirement(0,7,false)),List.of(edge("CURRENT_ACTION","VALIDATION","order:update")),List.of());
        assertNotEquals(before.revision(),after.revision());
        assertNotEquals(before.revision(),resolve(List.of(new Requirement(0,7,false)),List.of(edge("CURRENT_ACTION","EXECUTE","order:update")),List.of(new Requirement(0,8,true))).revision());
    }
    @Test void optionalGestureNeverCreatesAnIndependentPrerequisite() {
        var row=edge("INDEPENDENT_ACTION","LEGACY","order:update");row.put("dependency_usage","OPTIONAL_GESTURE");
        var result=resolve(List.of(new Requirement(0,8,false)),List.of(row),List.of(new Requirement(0,9,false)));
        assertEquals(List.of(new Requirement(0,8,false)),result.requirements());assertTrue(result.independentPermissionIds().isEmpty());
    }
    @Test void ambiguityCrossScopeAndStaleRegistryFailClosed() {
        var row=edge("CURRENT_ACTION","EXECUTE","order:update");
        assertFalse(resolve(List.of(new Requirement(0,7,false)),List.of(row,new HashMap<>(row)),List.of()).issue().isEmpty());
        row.put("binding_scope","TENANT");assertFalse(resolve(List.of(new Requirement(0,7,false)),List.of(row),List.of()).issue().isEmpty());
        row.put("binding_scope","PLATFORM");row.put("operation_revision",null);
        assertFalse(resolve(List.of(new Requirement(0,7,false)),List.of(row),List.of()).issue().isEmpty());
    }

    @Test void onlyVerifiedCurrentActionExecutionEdgesContributeReadOnlyExecutionPoints() {
        var own=List.of(new Requirement(0,7,false));
        var row=edge("CURRENT_ACTION","EXECUTE","order:update");
        row.put("execution_point","order.commit");
        assertEquals(List.of("order.commit"),resolve(own,List.of(row),List.of()).currentExecutionPoints());
        for(String purpose:List.of("AUXILIARY_READ","REFERENCE_QUERY","VALIDATION","REFRESH","LEGACY")){
            var nonExecution=new HashMap<>(row);
            nonExecution.put("dependency_purpose",purpose);
            assertTrue(resolve(own,List.of(nonExecution),List.of()).currentExecutionPoints().isEmpty());
        }
        for(var override:Map.of("authorization_relation","INDEPENDENT_ACTION","dependency_usage","OPTIONAL_GESTURE",
                "binding_scope","TENANT","resource_level","TENANT","business_action","order:other").entrySet()){
            var other=new HashMap<>(row);
            other.put(override.getKey(),override.getValue());
            assertTrue(resolve(own,List.of(other),List.of()).currentExecutionPoints().isEmpty());
        }
        assertTrue(resolve(own,List.of(row,row),List.of()).currentExecutionPoints().isEmpty());
        row.put("operation_revision",null);
        assertTrue(resolve(own,List.of(row),List.of()).currentExecutionPoints().isEmpty());
    }
    private static JdbcNavigationBusinessRequirements.Resolved resolve(List<Requirement> own,List<Map<String,Object>> edges,List<Requirement> api) {
        return JdbcNavigationBusinessRequirements.resolve(List.of(1L),"PLATFORM",null,Map.of(1L,own),edges,Map.of(2L,api),Set.of()).get(1L);
    }
    private static Map<String,Object> edge(String relation,String purpose,String action) {
        var row=new HashMap<String,Object>();row.put("owner_id",1L);row.put("edge_id",2L);row.put("id",2L);row.put("binding_id","order-update");
        row.put("enabled",true);row.put("tenant_id",null);row.put("resource_level","PLATFORM");row.put("binding_scope","PLATFORM");
        row.put("permission_id",7L);row.put("permission_enabled",true);row.put("operation_revision",1L);row.put("action","order:update");
        row.put("dependency_usage","REQUIRED");row.put("authorization_relation",relation);row.put("dependency_purpose",purpose);row.put("business_action",action);row.put("method","GET");
        return row;
    }
}
