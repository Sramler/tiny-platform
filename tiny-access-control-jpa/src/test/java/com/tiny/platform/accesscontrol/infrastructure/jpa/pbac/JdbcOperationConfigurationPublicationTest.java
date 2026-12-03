package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

class JdbcOperationConfigurationPublicationTest {
    private static final String OLD="test:object:read", NEXT="test:replacement:read", POINT="object.read";
    private static final AttributeSchema SCHEMA=new AttributeSchema(Map.of());
    private static final String DIGEST="a".repeat(64);
    private final FakeJdbc jdbc=new FakeJdbc();
    private final OperationRegistry current=new OperationRegistry(List.of(
        new OperationRegistry.Operation(OLD,"object",Set.of(POINT),SCHEMA),
        control("propose"),control("approve"),control("read")));
    private static OperationRegistry.Operation control(String verb) {
        return new OperationRegistry.Operation("test:policy:"+verb,"policy-release",Set.of("policy-release."+verb),SCHEMA);
    }
    private PolicyRelease candidate(String changedPoint,String next) {
        var definitions=new ArrayList<ConfigurationChanges.Definition>();var bindings=new ArrayList<ConfigurationChanges.Binding>();
        for(var operation:current.operations()) {
            String action=operation.executionPoints().contains(changedPoint)?next:operation.action();
            definitions.add(new ConfigurationChanges.Definition(action,operation.resourceType(),List.of(),false));
            operation.executionPoints().forEach(point->bindings.add(new ConfigurationChanges.Binding(point,action)));
        }
        return new PolicyRelease(2,List.of(),List.of(),new ConfigurationChanges(List.of(new ConfigurationChanges.OperationChange(1,DIGEST,definitions,bindings)),List.of()));
    }
    private JdbcOperationConfigurationPublication publication() {
        return new JdbcOperationConfigurationPublication(jdbc,List.of(new ExecutionContract.Module("test-owner",
                current.operations().stream().map(operation->new ExecutionContract(operation.resourceType(),operation.executionPoints(),operation.attributeSchema())).toList())));
    }
    @Test void registeredUnusedReplacementCanBeValidatedWithoutActivatingIt() {
        var candidate=candidate(POINT,NEXT);var proposed=publication().validate(candidate,current,false);
        assertEquals(NEXT,proposed.requireExecutionPoint(POINT).action());
        assertEquals(OLD,current.requireExecutionPoint(POINT).action());
        assertEquals(0,jdbc.writes);
    }
    @Test void resourceRequirementsAndClassifiedDependenciesCannotBeReinterpretedByMappingPublication() {
        for(String table:List.of("menu_permission_requirement","ui_action_permission_requirement","api_endpoint_permission_requirement","menu_api_dependency","ui_action_api_dependency")) {
            jdbc.targetTable=table;jdbc.targetAction=OLD;
            var denied=assertThrows(AccessDeniedException.class,()->publication().validate(candidate(POINT,NEXT),current,false),table);
            assertTrue(denied.getMessage().contains("reviewed association conversion"));assertEquals(0,jdbc.writes);
        }
    }
    @Test void tenantTemplateEligibilityCannotExpandWithoutExecutionScopeEvidence() {
        var unchanged=candidate(POINT,OLD);
        var original=unchanged.configurationChanges().operations().getFirst();
        var definitions=original.definitions().stream().map(definition->new ConfigurationChanges.Definition(
                definition.action(),definition.resourceType(),definition.attributes(),definition.action().equals(OLD))).toList();
        var widened=new ConfigurationChanges.OperationChange(original.baseRevision(),original.baseDigest(),definitions,original.bindings());
        var release=new PolicyRelease(2,List.of(),List.of(),new ConfigurationChanges(List.of(widened),List.of()));
        var rejected=assertThrows(AccessDeniedException.class,()->publication().validate(release,current,false));
        assertTrue(rejected.getMessage().contains("execution-scope capability"));
        assertFalse(current.allowsTenantTemplate(OLD));
        assertEquals(0,jdbc.writes);
    }
    @Test void publicationCannotDeclareFieldsWithoutAnExecutableFieldCapability() {
        var original=candidate(POINT,OLD).configurationChanges().operations().getFirst();
        var definitions=original.definitions().stream().map(definition->new ConfigurationChanges.Definition(
                definition.action(),definition.resourceType(),definition.attributes(),false,
                definition.action().equals(OLD)?new FieldAccess.Capabilities(Set.of("name"),Set.of()):null)).toList();
        var change=new ConfigurationChanges.OperationChange(original.baseRevision(),original.baseDigest(),definitions,original.bindings());
        var release=new PolicyRelease(2,List.of(),List.of(),new ConfigurationChanges(List.of(change),List.of()));
        assertThrows(IllegalArgumentException.class,()->publication().validate(release,current,false));
        assertEquals(0,jdbc.writes);
    }
    @Test void tenantTemplateEligibilityMayRemainOrBeRestricted() {
        var allowed=new OperationRegistry(current.operations(),"test",Set.of(OLD));
        var restricted=publication().validate(candidate(POINT,OLD),allowed,false);
        assertFalse(restricted.allowsTenantTemplate(OLD));
        assertEquals(0,jdbc.writes);
    }
    @Test void dormantTargetRoleBindingOrActivationReceiptCannotBeRevived() {
        for(String table:List.of("role_permission","pbac_source_authorization_receipt","account_baseline_rule","pbac_policy_release","pbac_workload_grant","operation_verification_policy")) {
            jdbc.targetTable=table;
            assertThrows(AccessDeniedException.class,()->publication().validate(candidate(POINT,NEXT),current,false),table);
            assertEquals(0,jdbc.writes);
        }
    }
    @Test void existingWorkloadOrVerificationRulesCannotBeOrphanedByRenaming() {
        for(String table:List.of("pbac_workload_grant","operation_verification_policy")) {
            jdbc.targetAction=OLD;jdbc.targetTable=table;
            assertThrows(AccessDeniedException.class,()->publication().validate(candidate(POINT,NEXT),current,false),table);
            assertEquals(0,jdbc.writes);
        }
    }
    @Test void proposalApprovalAndReadMappingsCannotAuthorizeTheirOwnReplacement() {
        for(String verb:List.of("propose","approve","read")) {
            assertThrows(AccessDeniedException.class,()->publication().validate(candidate("policy-release."+verb,"test:replacement:"+verb),current,false));
            assertEquals(0,jdbc.writes);
        }
    }
    private PolicyRelease baselineCandidate(String action,String resource,PolicyModel.Condition condition) {
        String encoded=new String(new PolicyReleaseCodec().encodeCondition(jdbc.baselineCondition),StandardCharsets.UTF_8);
        String digest=JdbcOperationConfiguration.sha(OLD+"\tobject\t1\t"+encoded+"\n");
        var change=new ConfigurationChanges.BaselineChange("SELF_SERVICE","PLATFORM",1,digest,true,
                List.of(new ConfigurationChanges.BaselineRule(action,resource,condition)));
        return new PolicyRelease(2,List.of(),List.of(),new ConfigurationChanges(List.of(),List.of(change)));
    }
    @Test void systemBaselineCannotAddAnExistingAdministrativeCapabilityOrBroadenItsRange() {
        assertThrows(AccessDeniedException.class,()->publication().validate(baselineCandidate("test:policy:read","policy-release",new PolicyModel.Constant(true)),current,false));
        jdbc.baselineCondition=new PolicyModel.Constant(false);
        assertThrows(AccessDeniedException.class,()->publication().validate(baselineCandidate(OLD,"object",new PolicyModel.Constant(true)),current,false));
        assertEquals(0,jdbc.writes);
    }
    @Test void baselineNarrowingIsOnlyAValidatedDraftBeforeApproval() {
        var candidate=baselineCandidate(OLD,"object",new PolicyModel.Constant(false));
        assertSame(current,publication().validate(candidate,current,false));
        assertEquals(0,jdbc.writes);
    }
    private static final class FakeJdbc extends JdbcTemplate {
        String targetTable,targetAction=NEXT;int writes;
        PolicyModel.Condition baselineCondition=new PolicyModel.Constant(true);
        @Override public Map<String,Object> queryForMap(String sql) {return Map.of("revision",1L,"digest",DIGEST,"enabled",true);}
        @Override public Map<String,Object> queryForMap(String sql,Object... args) {
            String encoded=new String(new PolicyReleaseCodec().encodeCondition(baselineCondition),StandardCharsets.UTF_8);
            return Map.of("revision",1L,"digest",JdbcOperationConfiguration.sha(OLD+"\tobject\t1\t"+encoded+"\n"),"enabled",true);
        }
        @Override public <T> List<T> query(String sql,RowMapper<T> mapper,Object... args) {
            String encoded=new String(new PolicyReleaseCodec().encodeCondition(baselineCondition),StandardCharsets.UTF_8);
            Object[] row={OLD,"object",encoded,1L};
            ResultSet rs=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,values)->switch(method.getName()) {
                case "getString"->(String)row[((Integer)values[0])-1];case "getLong"->((Number)row[((Integer)values[0])-1]).longValue();default->throw new UnsupportedOperationException(method.getName());
            });
            try{return List.of(mapper.mapRow(rs,0));}catch(java.sql.SQLException error){throw new IllegalStateException(error);}
        }
        @Override public <T> T queryForObject(String sql,Class<T> type,Object... args) {
            String action=args[0].toString();
            long count=sql.contains("FROM permission WHERE")?1L:0L;
            if(targetAction.equals(action)&&targetTable!=null&&sql.contains("FROM "+targetTable+" "))count=1;
            return type.cast(Long.valueOf(count));
        }
        @Override public int update(String sql,Object... args){writes++;throw new AssertionError("Candidate validation must not write");}
    }
}
