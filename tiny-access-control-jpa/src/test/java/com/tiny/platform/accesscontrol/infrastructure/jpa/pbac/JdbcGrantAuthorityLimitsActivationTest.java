package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
class JdbcGrantAuthorityLimitsActivationTest {
    final Scope scope=new Scope(ScopeKind.PLATFORM,"platform");
    final GrantAuthorityLimitsCodec codec=new GrantAuthorityLimitsCodec();
    final String action=JdbcGrantAuthorityLimitsStore.ACTION(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),resource="permission-grant-condition";
    @Test void newGrantAdministratorCannotGetImplicitAll(){
        var db=new Rows(false,false);
        assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.activate(db,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,scope,action,resource,null,"new",15,LocalDateTime.now()));
        assertTrue(db.writes.isEmpty());
    }
    @Test void reactivationPreservesSameImmutableCeilingAndParentPrecedesChildReceipt(){
        var db=new Rows(false,false);var prior=new JdbcSourceAuthorizationStore.Prior("old",new SourceAuthorization("old",scope,action,resource,List.of()));
        JdbcSourceAuthorizationStore.activate(db,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,scope,action,resource,prior,"new",15,LocalDateTime.now());
        assertTrue(db.writes.get(0).startsWith("INSERT INTO pbac_source_authorization_receipt"));
        assertTrue(db.writes.get(1).startsWith("INSERT INTO pbac_grant_limit_receipt"));
        assertTrue(db.writes.getLast().startsWith("UPDATE pbac_source_authorization"));
        assertEquals(codec.encode(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of())),db.ceiling);
    }
    @Test void lostCeilingOrFailedAppendStopsCurrentActivation(){
        var prior=new JdbcSourceAuthorizationStore.Prior("old",new SourceAuthorization("old",scope,action,resource,List.of()));
        var missing=new Rows(true,false);assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.activate(missing,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,scope,action,resource,prior,"new",15,LocalDateTime.now()));assertTrue(missing.writes.isEmpty());
        var failed=new Rows(false,true);assertThrows(IllegalStateException.class,()->JdbcSourceAuthorizationStore.activate(failed,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,scope,action,resource,prior,"new",15,LocalDateTime.now()));
        assertTrue(failed.writes.stream().noneMatch(s->s.startsWith("UPDATE pbac_source_authorization")));
    }
    @Test void configurableWorkloadPermissionNamesStillRequireExplicitCeilings() {
        for(String point:List.of("workload-source.propose","workload-source.approve")) {
            var configured="customer:source:"+(point.endsWith("propose")?"request":"review");
            var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(configured,"workload-source",Set.of(point),new AttributeSchema(Map.of()))),"test");
            assertTrue(JdbcGrantAuthorityLimitsStore.requiresLimits(configured,registry));
            var db=new Rows(false,false);
            assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.activate(db,registry,1,scope,configured,"workload-source",null,"new",15,LocalDateTime.now()));
            assertTrue(db.writes.isEmpty());
            assertFalse(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(configured,"workload-source",new Constant(true)))).covers(configured,"workload-source",new Constant(true),Map.of(),JdbcGrantAuthorityLimitsStore.requiresLimits(configured,registry)));
        }
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("customer:source:read","workload-source",Set.of("workload-source.read"),new AttributeSchema(Map.of()))),"test");
        assertFalse(JdbcGrantAuthorityLimitsStore.requiresLimits("customer:source:read",registry));
    }
    class Rows extends JdbcTemplate{
        final boolean missing,fail;final List<String>writes=new ArrayList<>();String ceiling;
        Rows(boolean missing,boolean fail){this.missing=missing;this.fail=fail;}
        @Override public List<Map<String,Object>>queryForList(String sql,Object...args){
            if(sql.startsWith("SELECT l.document")){if(missing)return List.of();String doc=codec.encode(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of()));return List.of(Map.of("document",doc,"document_sha256",JdbcGrantAuthorityLimitsStore.hash(doc)));}
            assertTrue(sql.contains("SELECT c.condition_document,c.revision"));return List.of(Map.of("condition_document","{\"kind\":\"constant\",\"value\":true}","revision",1L,"binding_generation",1L,"condition_generation",2L));
        }
        @Override public int update(String sql,Object...args){writes.add(sql);if(sql.startsWith("INSERT INTO pbac_grant_limit_receipt")){ceiling=(String)args[1];if(fail)return 0;}return 1;}
    }
}
