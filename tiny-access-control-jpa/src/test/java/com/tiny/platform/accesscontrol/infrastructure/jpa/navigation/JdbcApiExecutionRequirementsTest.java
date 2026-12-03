package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.InvalidConfiguration;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class JdbcApiExecutionRequirementsTest {
    private static final AttributeSchema SCHEMA=new AttributeSchema(Map.of());
    private final Rows jdbc=new Rows();
    private static Requirement r(int group,long permission){return new Requirement(group,permission,false);}
    private static ExecutionContract contract(String point){return new ExecutionContract("object",Set.of(point),SCHEMA);}
    private JdbcApiExecutionRequirements validator(boolean composite,boolean reviewed) {
        var edit=contract("object.edit");
        if(reviewed)edit=composite?edit.withEntryChecks("object.edit",List.of(Set.of("object.edit","object.read"))):edit.withPrimaryChecks();
        var contracts=List.of(new ExecutionContract.Module("object",List.of(edit,contract("object.read").withPrimaryChecks(),contract("object.list").withPrimaryChecks())));
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("customer:object:edit","object",Set.of("object.edit"),SCHEMA),
            new OperationRegistry.Operation("customer:object:read","object",Set.of("object.read"),SCHEMA),new OperationRegistry.Operation("customer:object:list","object",Set.of("object.list"),SCHEMA)));
        return new JdbcApiExecutionRequirements(jdbc,registry,contracts);
    }
    @Test void realIndependentReadMustBePreservedWithoutCreatingAnyAuthorization() {
        var validator=validator(true,true);
        validator.validateChange(10,null,List.of(r(0,1),r(0,2)));
        assertThrows(InvalidConfiguration.class,()->validator.validateChange(10,null,List.of(r(0,1))));
        assertEquals(0,jdbc.writes);
    }
    @Test void arbitraryAdditionalPositiveAndNegativeConditionsAreRejectedForReviewedEntry() {
        var validator=validator(false,true);
        assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,null,List.of(r(0,1),r(0,2))));
        assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,null,List.of(r(0,1),new Requirement(0,2,true))));
        validator.validateChange(10,null,List.of(r(0,1)));
    }
    @Test void unreviewedEntryKeepsExistingSemanticsAndDoesNotPretendToBePrimaryOnly() {
        validator(false,false).validateChange(10,null,List.of(r(0,1),new Requirement(0,2,true)));
        assertEquals(0,jdbc.permissionReads);assertEquals(0,jdbc.writes);
    }
    @Test void sharedEndpointChecksEachActualCommandAndExactSelectedBranch() {
        jdbc.points=List.of("object.edit","object.read","object.list");
        var validator=validator(false,true);
        validator.validateChange(10,null,List.of(r(0,1),r(1,2),r(2,3)));
        assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,null,List.of(r(0,1))));
        jdbc.requirements=List.of(Map.of("requirement_group",0,"permission_id",2L,"negated",false));
        validator.validateNewLink(10,null,"object.read");
        assertThrows(IllegalArgumentException.class,()->validator.validateNewLink(10,null,"tenant.object.read"));
    }
    @Test void malformedBindingAndWrongScopePermissionFailBeforeAnyMutation() {
        var validator=validator(false,true);jdbc.ambiguous=true;
        assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,null,List.of(r(0,1))));
        jdbc.ambiguous=false;jdbc.missingPermission=true;
        assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,7L,List.of(r(0,1))));
        assertEquals(0,jdbc.writes);
    }
    @Test void existingUnrelatedDefinitionsAreNotReadByTheTargetValidator() {
        validator(false,true).validateChange(10,7L,List.of(r(0,1)));
        assertEquals(List.of(10L,7L,"TENANT","TENANT"),jdbc.bindingArguments);
        assertTrue(jdbc.bindingSql.contains("a.id=? AND a.tenant_id <=> ?"));
        assertTrue(jdbc.bindingSql.endsWith("FOR SHARE"));
    }
    @Test void brokenRegistryAndRepositoryRemainServerFailuresRatherThanUserConfigurationErrors() {
        var validator=validator(false,true);jdbc.unregisteredAction=true;
        var registryFailure=assertThrows(IllegalArgumentException.class,()->validator.validateChange(10,null,List.of(r(0,1))));
        assertFalse(registryFailure instanceof InvalidConfiguration);
        jdbc.unregisteredAction=false;jdbc.repositoryFailure=true;
        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,()->validator.validateChange(10,null,List.of(r(0,1))));
        assertEquals(0,jdbc.writes);
    }
    private static final class Rows extends JdbcTemplate {
        List<String> points=List.of("object.edit");boolean ambiguous,missingPermission,unregisteredAction,repositoryFailure;int writes,permissionReads;
        String bindingSql;List<Object> bindingArguments;
        List<Map<String,Object>> requirements=List.of();
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            if(repositoryFailure)throw new org.springframework.dao.DataAccessResourceFailureException("Repository unavailable");
            if(sql.startsWith("SELECT b.id")){
                bindingSql=sql;bindingArguments=Arrays.asList(args);var result=new ArrayList<Map<String,Object>>();
                for(int i=0;i<points.size();i++)result.add(Map.of("binding_id",1L,"command_key","COMMAND"+i,"execution_point",points.get(i)));
                if(ambiguous)result.add(Map.of("binding_id",2L,"execution_point","object.read"));return result;
            }
            if(sql.startsWith("SELECT requirement_group"))return requirements;
            if(sql.startsWith("SELECT id,permission_code")){permissionReads++;if(missingPermission)return List.of();
                var result=new ArrayList<Map<String,Object>>();var actions=Map.of(1L,"customer:object:edit",2L,"customer:object:read",3L,"customer:object:list");
                for(int i=0;i<args.length-1;i++)result.add(Map.of("id",args[i],"permission_code",unregisteredAction?"customer:object:missing":actions.get(args[i])));return result;
            }
            throw new AssertionError("Unexpected query");
        }
        @Override public int update(String sql,Object... args){writes++;throw new AssertionError("Validation must never write");}
    }
}
