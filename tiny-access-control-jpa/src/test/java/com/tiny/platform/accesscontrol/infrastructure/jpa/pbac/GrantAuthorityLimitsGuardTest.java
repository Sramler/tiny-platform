package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
class GrantAuthorityLimitsGuardTest {
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    static final String TARGET="business:item:read",RESOURCE="item";
    static final Attribute OWNER=new Attribute(Namespace.RESOURCE,"ownerId");
    final GrantAuthorityLimitsCodec codec=new GrantAuthorityLimitsCodec();
    final Condition range=new Equal(OWNER,new Text("7"));
    final Request request=new Request("7",SCOPE,SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),true,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text("9"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new Text(TARGET)),NOW);
    // The guard resolves its independent governance action from the same registry as the target.
    final OperationRegistry registry=new OperationRegistry(List.of(
            com.tiny.platform.testsupport.OperationConfigurationFixture.load().requireExecutionPoints(Set.of("role.grant-condition.write")),
            new OperationRegistry.Operation(TARGET,RESOURCE,Set.of("item.read"),new AttributeSchema(Map.of(OWNER,AttributeSchema.Type.TEXT)))));
    Grant source(String id,Condition condition,List<Policy> allows){return new Grant(id,id,"7",SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),condition,NOW.minusSeconds(1),NOW.plusSeconds(60),new SourceAuthorization(id,SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),allows));}
    GrantAuthorityLimits bounded(){return new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(TARGET,RESOURCE,range)));}
    void check(Rows db,List<Grant> sources,Condition proposed,boolean changing){new GrantAuthorityLimitsGuard(db,registry).require(request,sources,new PolicyRelease(15,List.of(),List.of()),TARGET,proposed,changing,NOW.plusSeconds(60));}
    @Test void validSubsetSucceedsAndWideningRejectsWithoutWriting(){
        var db=new Rows(Map.of("bounded",bounded()));var sources=List.of(source("bounded",new Constant(true),List.of()));
        assertDoesNotThrow(()->check(db,sources,range,false));
        assertThrows(AccessDeniedException.class,()->check(db,sources,new Constant(true),false));
        assertThrows(AccessDeniedException.class,()->check(db,sources,new Equal(OWNER,new Text("8")),false));
        assertThrows(AccessDeniedException.class,()->check(db,sources,range,true));assertEquals(0,db.writes);
    }
    @Test void cannotBorrowWideCeilingFromAnotherSourcesDifferentRoleCondition(){
        var db=new Rows(Map.of("wide",GrantAuthorityLimits.unrestricted(),"bounded",bounded()));
        var sources=List.of(source("wide",new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text("8")),List.of()),source("bounded",new Constant(true),List.of()));
        assertThrows(AccessDeniedException.class,()->check(db,sources,new Constant(true),false));assertFalse(db.read.contains("wide"));assertEquals(0,db.writes);
    }
    @Test void activationAllowRestrictionsAndUnknownSourceCannotBeBypassed(){
        var policy=new Policy("role-eight",SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),Effect.ALLOW,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text("8")),Set.of());
        var db=new Rows(Map.of("wide",GrantAuthorityLimits.unrestricted(),"bounded",bounded()));
        assertThrows(AccessDeniedException.class,()->check(db,List.of(source("wide",new Constant(true),List.of(policy)),source("bounded",new Constant(true),List.of())),new Constant(true),false));
        var unknown=new Equal(new Attribute(Namespace.RESOURCE,"missing"),new Text("x"));
        assertThrows(AccessDeniedException.class,()->check(db,List.of(source("wide",unknown,List.of()),source("bounded",new Constant(true),List.of())),range,false));
    }
    @Test void missingOrTamperedReceiptNeverFallsBackToWide(){
        assertThrows(AccessDeniedException.class,()->check(new Rows(Map.of()),List.of(source("missing",new Constant(true),List.of())),range,false));
        var tampered=new Rows(Map.of("wide",GrantAuthorityLimits.unrestricted())){@Override public List<Map<String,Object>>queryForList(String sql,Object...args){return List.of(Map.of("document",codec.encode(GrantAuthorityLimits.unrestricted()),"document_sha256","0".repeat(64)));}};
        assertThrows(AccessDeniedException.class,()->check(tampered,List.of(source("wide",new Constant(true),List.of())),range,false));
    }
    class Rows extends JdbcTemplate{
        final Map<String,GrantAuthorityLimits> values;final Set<String>read=new HashSet<>();int writes;
        Rows(Map<String,GrantAuthorityLimits> values){this.values=values;}
        @Override public List<Map<String,Object>>queryForList(String sql,Object...args){assertTrue(sql.contains("JOIN pbac_source_authorization_receipt"));String id=(String)args[0];read.add(id);var value=values.get(id);if(value==null)return List.of();String document=codec.encode(value);return List.of(Map.of("document",document,"document_sha256",JdbcGrantAuthorityLimitsStore.hash(document)));}
        @Override public int update(String sql,Object...args){writes++;throw new AssertionError("Range validation cannot mutate sources");}
    }
}
