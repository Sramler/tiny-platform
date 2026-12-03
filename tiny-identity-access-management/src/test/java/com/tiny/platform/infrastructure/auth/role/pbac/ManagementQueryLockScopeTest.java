package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.PermissionListItemDto;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionQueries;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real public query/SQL compiler/final PEP; SQL transport is controlled, not a MySQL race proof. */
class ManagementQueryLockScopeTest {
    enum Kind { ROLE, PERMISSION, CATALOG, MEMBERSHIP, PERMISSION_BINDINGS, PLATFORM_USER }
    static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
    @ParameterizedTest @EnumSource(Kind.class)
    void filteredResultLocksOnlyReturnedObjectAndRechecksItsPolicy(Kind kind){
        var f=new Fixture(kind);f.run(()->assertEquals(1,f.query()));
        assertEquals(kind==Kind.PERMISSION_BINDINGS||kind==Kind.PLATFORM_USER?2:1,f.locked.size());
        assertTrue(f.locked.stream().allMatch(sql->sql.contains("id=?")||sql.contains("principal_id=?")||sql.contains(":id")||sql.contains(":selectedRole")));
        assertTrue(f.locked.stream().allMatch(sql->sql.endsWith("FOR SHARE")&&!sql.contains("10001")));
        assertEquals(2,f.audit.size());assertEquals("QUERY_FILTER_REQUIRED",f.audit.getLast().decision().reason());
        assertEquals(1,f.tx.commits);
    }
    @ParameterizedTest @EnumSource(Kind.class)
    void changedReturnedObjectRejectsWholeSnapshot(Kind kind){
        var f=new Fixture(kind);f.drift=true;
        f.run(()->assertEquals(409,assertThrows(ResponseStatusException.class,f::query).getStatusCode().value()));
        assertTrue(f.audit.isEmpty());assertEquals(1,f.tx.rollbacks);
    }
    @ParameterizedTest @EnumSource(Kind.class)
    void finalObjectDecisionRejectsOutOfScopeSqlResult(Kind kind){
        var f=new Fixture(kind);f.allowedId="41";
        f.run(()->assertThrows(PbacExecutionService.AuthorizationRejected.class,f::query));
        assertEquals(1,f.tx.rollbacks);assertEquals(1,f.audit.size());
        assertNotEquals(PolicyModel.Outcome.ALLOW,f.audit.getFirst().decision().outcome());
    }
    static final class Tx extends AbstractPlatformTransactionManager{
        int commits,rollbacks;protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus s){commits++;}protected void doRollback(DefaultTransactionStatus s){rollbacks++;}
    }
    static final class Fixture {
        final Kind kind;final Tx tx=new Tx();final JdbcTemplate jdbc=mock(JdbcTemplate.class);
        final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class);
        final List<PbacExecutionService.AuditRecord> audit=new ArrayList<>();final List<String> locked=new ArrayList<>();
        final Object service;boolean drift;String allowedId="42";
        @SuppressWarnings("unchecked") Fixture(Kind kind){
            this.kind=kind;var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
            var releases=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(MockMakers.INLINE));
            when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(),List.of()));
            var platform=mock(JdbcPlatformRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
            var tenant=mock(JdbcTenantRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
            when(platform.execute(eq(7L),anyString(),any())).thenAnswer(call->{
                String action=call.getArgument(1);var codec=new PolicyReleaseCodec();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
                String condition=new String(codec.encodeCondition(condition()),StandardCharsets.UTF_8);
                String proof=new String(codec.encodeSourceAuthorization(new PolicyModel.SourceAuthorization("source",scope,action,registry.requireAction(action).resourceType(),List.of())),StandardCharsets.UTF_8);
                var g=new PlatformRoleGrantReader.GrantView(1,2,3,action,NOW.minusSeconds(1),NOW.plusSeconds(60),4,condition,proof);
                return call.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(g),NOW,NOW.plusSeconds(60)));
            });
            when(tenant.execute(eq(7L),eq(21L),anyString(),any())).thenAnswer(call->{
                String action=call.getArgument(2);var codec=new PolicyReleaseCodec();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21");
                var g=new TenantRoleGrantReader.GrantView(7,21,1,2,3,4,action,NOW.minusSeconds(1),NOW.plusSeconds(60),5,
                    new String(codec.encodeCondition(condition()),StandardCharsets.UTF_8),new String(codec.encodeSourceAuthorization(new PolicyModel.SourceAuthorization("source",scope,action,registry.requireAction(action).resourceType(),List.of())),StandardCharsets.UTF_8));
                return call.<Function<JdbcTenantRoleGrantFence.Sources,Object>>getArgument(3).apply(new JdbcTenantRoleGrantFence.Sources(List.of(g),NOW,NOW.plusSeconds(60)));
            });
            service=switch(kind){
                case ROLE -> new JdbcRoleQueries(mock(DataSource.class),tx,releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,audit::add);
                case PERMISSION, PERMISSION_BINDINGS -> new JdbcPermissionQueries(mock(DataSource.class),tx,releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,audit::add);
                case CATALOG -> new JdbcPlatformRoleCatalogExecutor(mock(DataSource.class),tx,releases,platform,registry,Clock.fixed(NOW,ZoneOffset.UTC),audit::add);
                case PLATFORM_USER -> new JdbcPlatformUserQueries(mock(DataSource.class),tx,releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,audit::add);
                case MEMBERSHIP -> new JdbcTenantMembershipQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),mock(DataSource.class),tx,releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,audit::add);
            };
            ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"named",named);
            ReflectionTestUtils.setField(service,switch(kind){case ROLE->"platformSources";case PERMISSION,PERMISSION_BINDINGS->"platform";case CATALOG,MEMBERSHIP,PLATFORM_USER->"sources";},kind==Kind.MEMBERSHIP?tenant:platform);
            when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(25_001L);
            when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenAnswer(call->List.of(row(false)));
            when(named.queryForList(anyString(),anyMap())).thenAnswer(call->{String sql=call.getArgument(0);boolean current=sql.endsWith("FOR SHARE");if(current)locked.add(sql);return List.of(kind==Kind.PERMISSION_BINDINGS?binding(current&&drift):kind==Kind.PLATFORM_USER?user(current&&drift):member(false));});
            when(jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenAnswer(call->{locked.add(call.getArgument(0));return List.of(42L);});
            when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{locked.add(call.getArgument(0));return List.of(row(drift));});
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{locked.add(call.getArgument(0));return kind==Kind.PLATFORM_USER?List.of():List.of(member(drift));});
        }
        PolicyModel.Condition condition(){return new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,switch(kind){case ROLE->"roleId";case PERMISSION,PERMISSION_BINDINGS->"permissionId";case CATALOG,MEMBERSHIP->"id";case PLATFORM_USER->"userId";}),new PolicyModel.Text(allowedId));}
        Object row(boolean changed){return switch(kind){
            case ROLE->{var r=new RoleResponseDto(42L,changed?"Changed":"Name","role",null,false,true,null,null);r.setRiskLevel("NORMAL");r.setApprovalMode("NONE");yield r;}
            case PERMISSION,PERMISSION_BINDINGS->new PermissionListItemDto(42L,"test:item:read",changed?"Changed":"Name","test",true,null);
            case CATALOG->new PlatformRoleOptionDto(42L,"role",changed?"Changed":"Name",null,true,false,"NORMAL","NONE");
            case MEMBERSHIP->member(changed);case PLATFORM_USER->user(changed);
        };}
        Map<String,Object> user(boolean changed){return Map.of("id",42L,"user_id","42","username",changed?"changed":"actor","enabled",true,"builtin",false,"platform_status","ACTIVE","has_role",0L,"revision","1");}
        Map<String,Object> binding(boolean changed){var row=new HashMap<String,Object>();row.put("id",43L);row.put("role_id","43");row.put("permission_id","42");row.put("permission_code","test:item:read");row.put("code","role");row.put("name",changed?"changed":"role");row.put("role_enabled",1L);row.put("role_builtin",0L);row.put("permission_enabled",1L);row.put("risk_level","NORMAL");row.put("approval_mode","NONE");return row;}
        Map<String,Object> member(boolean changed){return Map.of("id",42L,"user_id",43L,"tenant_id",21L,"status",changed?"SUSPENDED":"ACTIVE","revision",0L,"identity_enabled",1L);}
        int query(){return switch(kind){
            case ROLE->{var result=((JdbcRoleQueries)service).list(new RoleRequestDto(),0,1);assertEquals(25_001,result.total());yield result.records().size();}
            case PERMISSION->((JdbcPermissionQueries)service).options(null,1).size();
            case PERMISSION_BINDINGS->((JdbcPermissionQueries)service).roles(42).size();
            case PLATFORM_USER->{var result=((JdbcPlatformUserQueries)service).list(null,null,null,org.springframework.data.domain.PageRequest.of(0,1));assertEquals(25_001,result.getTotalElements());yield result.getContent().size();}
            case CATALOG->((JdbcPlatformRoleCatalogExecutor)service).findOptions(null,1).size();
            case MEMBERSHIP->{var result=((JdbcTenantMembershipQueries)service).list(0,1);assertEquals(25_001,result.total());yield result.items().size();}
        };}
        void run(Runnable operation){
            Long tenant=kind==Kind.MEMBERSHIP?21L:null;TenantContext.clear();TenantContext.setActiveScopeType(tenant==null?"PLATFORM":"TENANT");
            if(tenant!=null){TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);}
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,tenant,"actor",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));
            try{operation.run();}finally{TenantContext.clear();SecurityContextHolder.clearContext();}
        }
    }
}
