package com.tiny.platform.workforce.application.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.authorization.contracts.WorkforceOperationContracts;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public dispatch, real query compiler/PDP/transaction; only current-source and SQL transport are controlled. */
class WorkforceExecutionLockScopeTest {
    static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
    static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
    static final PolicyModel.Scope SCOPE=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"1");
    static final List<ExecutionContract.Module> MODULES=List.copyOf(new WorkforceOperationContracts().modules());
    static final OperationRegistry REGISTRY=registry();
    static List<String> points(){return MODULES.stream().flatMap(m->m.operations().stream()).flatMap(c->c.executionPoints().stream()).sorted().toList();}
    static String action(String point){return REGISTRY.requireExecutionPoint(point).action();}

    @Test void allEightEntriesReadTheCurrentConfiguredActionsAndParentReadIsConditional(){
        assertEquals(8,points().size());OperationContracts.validateEntryChecks(MODULES);
        for(String point:points())assertEquals(List.of(Set.of(action(point))),OperationContracts.entryChecks(MODULES,point,REGISTRY).orElseThrow());
    }
    @TestFactory Stream<DynamicTest> eachPublicEntryPreservesObjectDenialAndCurrentSourceRevocation(){
        return points().stream().map(point->DynamicTest.dynamicTest(point,()->{
            var f=new Fixture();String key=point.startsWith("workforce.affiliation")?"unitId":"id";
            f.conditions.put(action(point),new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text("999")));
            f.asActor(()->{
                assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.invoke(point));
                assertEquals(point,f.decisions.getLast().invocation().executionPoint());
                assertNotEquals(PolicyModel.Outcome.ALLOW,f.decisions.getLast().decision().outcome());
                assertTrue(f.mutations.isEmpty());assertNoWrite(f.jdbc);
                int decisions=f.decisions.size();f.revoked=true;
                assertThrows(AccessDeniedException.class,()->f.invoke(point));
                assertEquals(decisions,f.decisions.size(),"Revoked source must not fabricate an object decision");
                assertEquals(2,f.transactions.rollbacks);
            });
        }));
    }
    @TestFactory Stream<DynamicTest> parentReadDenialStopsCreateAndUpdateBeforeAnyWrite(){
        return Stream.of("create","update").map(verb->DynamicTest.dynamicTest(verb,()->{
            var f=new Fixture();f.conditions.put(action("workforce.organization.command.read"),new PolicyModel.Constant(false));
            f.asActor(()->{
                var command=new OrganizationCommands.Command(UUID.randomUUID(),verb.equals("create")?"ABSENT":"1",definition("1"));
                assertThrows(PbacExecutionService.AuthorizationRejected.class,()->{if(verb.equals("create"))f.commands.create(command);else f.commands.update(42,command);});
                assertEquals(Set.of(action("workforce.organization.command."+verb),action("workforce.organization.command.read")),f.requested);
                assertEquals(List.of("workforce.organization.command."+verb,"workforce.organization.command.read"),f.decisions.stream().map(d->d.invocation().executionPoint()).toList());
                assertEquals(PolicyModel.Outcome.ALLOW,f.decisions.getFirst().decision().outcome());
                assertNotEquals(PolicyModel.Outcome.ALLOW,f.decisions.getLast().decision().outcome());
                assertNoWrite(f.jdbc);assertTrue(f.mutations.isEmpty());
            });
        }));
    }
    @Test void organizationReadAndListOnlyLockReturnedObjects(){
        var f=new Fixture();f.asActor(()->{assertEquals("42",f.queries.read(42).id());assertEquals(1,f.queries.list().size());});
        var locks=statements(f.jdbc);
        assertEquals(2,locks.size());
        assertTrue(locks.stream().allMatch(sql->sql.contains("WHERE tenant_id=? AND id=? FOR SHARE")));
        assertTrue(locks.stream().noneMatch(sql->sql.contains("LIMIT 10001")));
        assertEquals(2,f.transactions.commits);
    }
    @Test void commandReadSharesTenantAnchorWhileGraphWritersKeepExclusiveAnchor(){
        var reader=new Fixture();reader.asActor(()->assertEquals("42",reader.commands.read(42).id()));
        verify(reader.jdbc).queryForList("SELECT id FROM tenant WHERE id=? FOR SHARE",Long.class,1L);
        assertTrue(statements(reader.jdbc).stream().noneMatch(sql->sql.equals("SELECT id FROM tenant WHERE id=? FOR UPDATE")));
        assertEquals(1,reader.transactions.commits);
        var writer=new Fixture();writer.asActor(()->writer.commands.update(42,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition(null))));
        verify(writer.jdbc).queryForList("SELECT id FROM tenant WHERE id=? FOR UPDATE",Long.class,1L);
        assertEquals(1,writer.transactions.commits);
    }
    @Test void organizationChangedAfterSnapshotRollsBackBeforeReturningOrAuthorizingStaleFacts(){
        var f=new Fixture();f.currentOrganization=new HashMap<>(f.currentOrganization);f.currentOrganization.put("name","changed");
        f.asActor(()->{assertEquals(409,assertThrows(ResponseStatusException.class,()->f.queries.list()).getStatusCode().value());assertTrue(f.decisions.isEmpty());assertEquals(1,f.transactions.rollbacks);});
    }
    @Test void affiliationReadLocksOnlyAuthorizedTuplesAndRejectsChangedCurrentRows(){
        var f=new Fixture();f.asActor(()->assertEquals(1,f.affiliations.byUser(15).size()));
        assertTrue(statements(f.jdbc).stream().allMatch(sql->sql.contains("tenant_id=? AND user_id=? AND unit_id=? FOR SHARE")));
        f.currentAffiliation=new OrganizationAffiliations.View("1","15","42","2",false,"INACTIVE",NOW,NOW);
        f.asActor(()->assertEquals(409,assertThrows(ResponseStatusException.class,()->f.affiliations.byUser(15)).getStatusCode().value()));
        assertEquals(1,f.transactions.rollbacks);
    }
    @Test void unchangedParentDoesNotScanUnrelatedOrganizationTrees(){
        var f=new Fixture();f.asActor(()->f.commands.update(42,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition(null))));
        assertTrue(statements(f.jdbc).stream().noneMatch(sql->sql.contains("parent_id=? ORDER BY")));
        assertEquals(1,f.mutations.size());
    }
    @Test void movedOrganizationLocksOnlyItsAffectedSubtree(){
        var f=new Fixture();f.children.put(42L,List.of(43L));f.children.put(43L,List.of(44L));
        f.asActor(()->f.commands.update(42,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition("1"))));
        assertEquals(List.of(42L,43L,44L),f.childRanges);
        assertTrue(statements(f.jdbc).stream().noneMatch(sql->sql.contains("WHERE tenant_id=? ORDER BY")));
        assertEquals(1,f.mutations.size());
    }
    @Test void parentChangeCannotPushAnExistingDescendantPastTheDepthLimit(){
        var f=new Fixture();for(long id=1;id<=49;id++)f.units.put(id,new OrganizationCommands.View(Long.toString(id),"1","1",new OrganizationCommands.Definition("ORG","p"+id,"Parent",id==49?null:Long.toString(id+1),0,"ACTIVE")));
        // Use a target outside the parent ancestry, with one child: 49 + 2 > 50.
        f.units.put(100L,new OrganizationCommands.View("100","1","1",definition(null)));f.children.put(100L,List.of(101L));
        f.asActor(()->assertThrows(IllegalArgumentException.class,()->f.commands.update(100,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition("1")))));
        assertNoWrite(f.jdbc);assertTrue(f.mutations.isEmpty());
    }
    @Test void affectedSubtreeCycleStillRejectsWithoutWriting(){
        var f=new Fixture();f.children.put(42L,List.of(43L));f.children.put(43L,List.of(42L));
        f.asActor(()->assertThrows(IllegalArgumentException.class,()->f.commands.update(42,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition("1")))));
        assertNoWrite(f.jdbc);
    }
    private static List<String> statements(JdbcTemplate jdbc){return mockingDetails(jdbc).getInvocations().stream().filter(i->i.getArguments().length>0&&i.getArguments()[0] instanceof String).map(i->i.getArgument(0,String.class)).toList();}
    private static void assertNoWrite(JdbcTemplate jdbc){assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(i->i.getMethod().getName().equals("update")));}
    static OrganizationCommands.Definition definition(String parent){return new OrganizationCommands.Definition("ORG","unit","Unit",parent,0,"ACTIVE");}
    static Map<String,Object> row(){var row=new HashMap<String,Object>();row.put("id",42L);row.put("tenant_id",1L);row.put("parent_id",null);row.put("unit_type","ORG");row.put("code","unit");row.put("name","Unit");row.put("sort_order",0);row.put("status","ACTIVE");row.put("created_at",LocalDateTime.ofInstant(NOW,ZoneOffset.UTC));row.put("created_by",15L);row.put("updated_at",LocalDateTime.ofInstant(NOW,ZoneOffset.UTC));return row;}
    static final class Transactions extends AbstractPlatformTransactionManager{
        int commits,rollbacks;protected Object doGetTransaction(){return new Object();}protected void doBegin(Object t,TransactionDefinition d){}protected void doCommit(DefaultTransactionStatus s){commits++;}protected void doRollback(DefaultTransactionStatus s){rollbacks++;}
    }
    static final class Fixture{
        final Transactions transactions=new Transactions();
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);
        final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class);
        final JdbcTenantRoleGrantFence sources=mock(JdbcTenantRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
        final JdbcPolicyReleaseStore releases=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(MockMakers.INLINE));
        final List<PbacExecutionService.AuditRecord> decisions=new ArrayList<>();
        final List<Object> mutations=new ArrayList<>();
        final Map<String,PolicyModel.Condition> conditions=new HashMap<>();
        final Map<Long,OrganizationCommands.View> units=new HashMap<>();
        final Map<Long,List<Long>> children=new HashMap<>();
        final List<Long> childRanges=new ArrayList<>();
        final JdbcOrganizationQueries queries;final JdbcOrganizationCommands commands;final JdbcOrganizationAffiliations affiliations;
        Map<String,Object> currentOrganization=row();
        OrganizationAffiliations.View currentAffiliation=new OrganizationAffiliations.View("1","15","42","1",false,"ACTIVE",NOW,null);
        Set<String> requested=Set.of();boolean revoked;
        Fixture(){
            units.put(42L,new OrganizationCommands.View("42","1","1",definition(null)));
            units.put(1L,new OrganizationCommands.View("1","1","1",new OrganizationCommands.Definition("ORG","parent","Parent",null,0,"ACTIVE")));
            when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(1,List.of(),List.of()));
            when(sources.execute(eq(15L),eq(1L),anyString(),any())).thenAnswer(i->held(Set.of(i.getArgument(2,String.class)),i.getArgument(3)));
            when(sources.executeActions(eq(15L),eq(1L),anySet(),any())).thenAnswer(i->held(i.getArgument(2),i.getArgument(3)));
            when(jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);if(sql.contains("parent_id=? ORDER BY")){long id=((Number)i.getArgument(3)).longValue();childRanges.add(id);return children.getOrDefault(id,List.of());}if(sql.contains("FROM tenant")||sql.contains("FROM `user`")||sql.contains("status='ACTIVE'"))return List.of(1L);return List.of();});
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);return sql.contains("FROM organization_unit WHERE tenant_id=? AND id=? FOR SHARE")?List.of(currentOrganization):List.of();});
            when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);if(sql.contains("organization_affiliation"))return List.of(currentAffiliation);if(sql.contains("organization_unit")){long id=((Number)i.getArgument(3)).longValue();var value=units.get(id);return value==null?List.of():List.of(value);}throw new AssertionError(sql);});
            when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row()));
            when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenAnswer(i->List.of(new OrganizationAffiliations.View("1","15","42","1",false,"ACTIVE",NOW,null)));
            when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);if(sql.startsWith("UPDATE organization_unit")){long id=((Number)i.getArgument(8)).longValue();var old=units.get(id);Object parent=i.getArgument(1);units.put(id,new OrganizationCommands.View(old.id(),"1",i.getArgument(5).toString(),definition(parent==null?null:parent.toString())));}return 1;});
            var source=mock(DataSource.class);var freshness=AuthenticationFreshnessPolicy.defaults();
            queries=new JdbcOrganizationQueries(freshness,source,transactions,releases,REGISTRY,CLOCK,ZoneOffset.UTC,decisions::addAll);
            commands=new JdbcOrganizationCommands(freshness,source,transactions,releases,REGISTRY,CLOCK,ZoneOffset.UTC,decisions::addAll,mutations::add);
            affiliations=new JdbcOrganizationAffiliations(freshness,source,transactions,releases,REGISTRY,CLOCK,ZoneOffset.UTC,decisions::addAll,mutations::add);
            for(Object service:List.of(queries,commands,affiliations)){ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"sources",sources);}
            ReflectionTestUtils.setField(queries,"named",named);ReflectionTestUtils.setField(affiliations,"named",named);
        }
        Object held(Set<String> actions,Function<JdbcTenantRoleGrantFence.Sources,Object> callback){
            requested=Set.copyOf(actions);if(revoked)throw new JdbcTenantRoleGrantFence.SourceRejected("Revoked");
            var codec=new PolicyReleaseCodec();var grants=actions.stream().map(action->{var operation=REGISTRY.requireAction(action);long permission=100L+points().indexOf(operation.executionPoints().stream().sorted().findFirst().orElseThrow());return new TenantRoleGrantReader.GrantView(15,1,2,3,4,permission,action,NOW.minusSeconds(1),NOW.plusSeconds(60),permission,new String(codec.encodeCondition(conditions.getOrDefault(action,new PolicyModel.Constant(true))),StandardCharsets.UTF_8),new String(codec.encodeSourceAuthorization(new PolicyModel.SourceAuthorization("source:"+action,SCOPE,action,operation.resourceType(),List.of())),StandardCharsets.UTF_8));}).toList();
            return callback.apply(new JdbcTenantRoleGrantFence.Sources(grants,NOW,NOW.plusSeconds(60)));
        }
        void asActor(Runnable run){
            var auth=UsernamePasswordAuthenticationToken.authenticated("actor","unused",List.of());SecurityContextHolder.getContext().setAuthentication(auth);
            try(var identity=mockStatic(CurrentSubjectIdentity.class,withSettings().mockMaker(MockMakers.INLINE));var tenant=mockStatic(TenantContext.class,withSettings().mockMaker(MockMakers.INLINE));var active=mockStatic(ActiveTenantResponseSupport.class,withSettings().mockMaker(MockMakers.INLINE))){
                identity.when(()->CurrentSubjectIdentity.resolveUserId(auth)).thenReturn(15L);tenant.when(TenantContext::getActiveTenantId).thenReturn(1L);tenant.when(TenantContext::getActiveScopeType).thenReturn("TENANT");tenant.when(TenantContext::getActiveScopeId).thenReturn(1L);active.when(()->ActiveTenantResponseSupport.resolveActiveTenantId(auth)).thenReturn(1L);run.run();
            }finally{SecurityContextHolder.clearContext();}
        }
        void invoke(String point){switch(point){
            case "workforce.organization.list"->queries.list();case "workforce.organization.read"->queries.read(42);
            case "workforce.affiliation.read"->affiliations.byUser(15);case "workforce.affiliation.write"->affiliations.write(15,42,new OrganizationAffiliations.Command(UUID.randomUUID(),"1",false,"ACTIVE"));
            case "workforce.organization.command.read"->commands.read(42);case "workforce.organization.command.create"->commands.create(new OrganizationCommands.Command(UUID.randomUUID(),"ABSENT",definition(null)));
            case "workforce.organization.command.update"->commands.update(42,new OrganizationCommands.Command(UUID.randomUUID(),"1",definition(null)));case "workforce.organization.command.delete"->commands.delete(42,new OrganizationCommands.Delete(UUID.randomUUID(),"1"));default->throw new AssertionError(point);
        }}
    }
    static OperationRegistry registry(){var operations=new ArrayList<OperationRegistry.Operation>();for(var module:MODULES)for(var contract:module.operations())operations.add(new OperationRegistry.Operation("customer:workforce:operation-"+operations.size(),contract.resourceType(),contract.executionPoints(),contract.attributeSchema()));return new OperationRegistry(operations);}
}
