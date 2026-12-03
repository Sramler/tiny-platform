package com.tiny.platform.infrastructure.auth.role.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.hibernate.query.NativeQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Repository boundaries are replaced; production policy compilation and projection mapping run. */
class PlatformRoleAssignmentRequestQueryImplTest {
    static final OperationRegistry REGISTRY=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    private static final Scope PLATFORM=new Scope(ScopeKind.PLATFORM,"platform");

    @BeforeEach void transaction() {TransactionSynchronizationManager.setActualTransactionActive(true);}
    @AfterEach void clearTransaction() {TransactionSynchronizationManager.clear();}

    static QueryAuthorization authorization(String point,String resource,Condition condition,boolean deny) {
        var operation=REGISTRY.requireExecutionPoint(point);
        var request=new Request("7",PLATFORM,PLATFORM,operation.action(),operation.resourceType(),true,
            Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text("7")),NOW);
        var grant=new Grant("test-grant","test-source","7",PLATFORM,operation.action(),operation.resourceType(),condition,NOW.minusSeconds(1),NOW.plusSeconds(300));
        var policies=new ArrayList<Policy>();
        policies.add(new Policy("test-allow",PLATFORM,operation.action(),operation.resourceType(),Effect.ALLOW,new Constant(true),Set.of()));
        if(deny)policies.add(new Policy("test-deny",PLATFORM,operation.action(),operation.resourceType(),Effect.DENY,new Constant(true),Set.of()));
        return new QueryAuthorization(new PbacExecutionService.Invocation(point,resource),request,List.of(grant),
            new PolicyRelease(1,policies,List.of()),NOW.plusSeconds(120));
    }
    static QueryAuthorization listAuthorization() {return authorization("role-approval.list","platform",new Constant(true),false);}

    static Object[] row(long id) {
        var time=LocalDateTime.of(2026,11,1,0,0);
        return new Object[]{id,8L,3L,7L,null,"REVOKE","PENDING","reason",null,null,time,null,null,"target",null,
            99L,4L,null,"PLATFORM",true,"TEST_ROLE","Test role",8L,time,time,"Platform reviewer"};
    }

    @Test void onlySelectedIdsAreCurrentLockedAndSnapshotOrderIsPreserved() {
        var first=row(9);var second=row(2);
        second[25]=null;
        var jdbc=new Queries(5000,List.of(first,second),List.of(second.clone(),first.clone()));
        var result=jdbc.repository().searchAuthorized(listAuthorization(),null,null,null,
            PageRequest.of(3,2,Sort.by(Sort.Order.desc("requestedAt"))));
        assertEquals(List.of(9L,2L),result.getContent().stream().map(r->r.getId()).toList());
        assertEquals(5000,result.getTotalElements());
        assertEquals(99L,result.getContent().getFirst().getTargetAssignmentId());
        assertEquals(4L,result.getContent().getFirst().getTargetAssignmentRevision());
        assertEquals("target",result.getContent().getFirst().getTargetUsername());
        assertEquals("Platform reviewer",result.getContent().getFirst().getTargetDisplayName());
        assertNull(result.getContent().getLast().getTargetDisplayName());
        assertEquals(3,jdbc.calls.size());
        assertFalse(jdbc.calls.get(0).sql.contains("FOR SHARE"));
        assertFalse(jdbc.calls.get(1).sql.contains("FOR SHARE"));
        assertEquals(6L,jdbc.calls.get(1).parameters.get("queryOffset"));
        var locked=jdbc.calls.get(2);
        assertEquals(List.of(2L,9L),locked.parameters.get("queryPageIds"));
        assertTrue(locked.sql.startsWith("SELECT STRAIGHT_JOIN "));
        assertEquals(3,locked.sql.split("FORCE INDEX \\(PRIMARY\\)",-1).length-1);
        assertTrue(locked.sql.contains("WHERE req.id IN (:queryPageIds) AND "));
        assertTrue(locked.sql.endsWith("ORDER BY req.id ASC FOR SHARE NOWAIT"));
        assertFalse(locked.sql.contains("OFFSET"));assertFalse(locked.sql.contains("LIMIT"));
        assertFalse(locked.parameters.containsKey("queryOffset"));
        assertEquals(jdbc.calls.get(1).scalars,locked.scalars);
        assertEquals(26,locked.scalars.size());
        assertFalse(jdbc.calls.getFirst().sql.contains("user_scope_profile"));
        for (var projection : List.of(jdbc.calls.get(1), locked)) {
            assertTrue(projection.sql.contains("platform_profile.scope_key='PLATFORM'"));
            assertTrue(projection.sql.contains("platform_profile.tenant_id IS NULL"));
            assertTrue(projection.sql.contains("target_user.deleted_at IS NULL"));
            assertTrue(projection.sql.contains("BINARY membership.status<>BINARY 'REMOVED'"));
        }
    }

    @Test void emptyLargeOffsetPageTakesNoBusinessLocksAndKeepsSnapshotCount() {
        var jdbc=new Queries(50_000,List.of(),List.of());
        var result=jdbc.repository().searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(1_000_000,200));
        assertTrue(result.isEmpty());assertEquals(50_000,result.getTotalElements());
        assertEquals(2,jdbc.calls.size());assertEquals(200_000_000L,jdbc.calls.get(1).parameters.get("queryOffset"));
        assertTrue(jdbc.calls.stream().noneMatch(call->call.sql.contains("FOR SHARE")));
    }

    @Test void policyAndExplicitFiltersAreReappliedToCurrentRows() {
        var condition=new All(List.of(new Equal(new Attribute(Namespace.RESOURCE,"requestedBy"),new Text("7")),
            new Equal(new Attribute(Namespace.RESOURCE,"roleEnabled"),new Flag(true))));
        var jdbc=new Queries(1,Collections.singletonList(row(5)),Collections.singletonList(row(5)));
        jdbc.repository().searchAuthorized(authorization("role-approval.detail","5",condition,false),5L,8L,"PENDING",PageRequest.of(0,1));
        var snapshot=jdbc.calls.get(0);var locked=jdbc.calls.get(2);
        assertTrue(locked.sql.contains(snapshot.sql.substring(snapshot.sql.indexOf(" WHERE ")+7)));
        snapshot.parameters.forEach((key,value)->assertEquals(value,locked.parameters.get(key),key));
        assertEquals(5L,locked.parameters.get("queryRequestId"));
        assertEquals(8L,locked.parameters.get("queryTarget"));assertEquals("PENDING",locked.parameters.get("queryStatus"));
        assertTrue(locked.sql.contains("req.requested_by"));assertTrue(locked.sql.contains("pr.enabled"));
        assertTrue(locked.sql.contains("pr.tenant_id IS NULL"));
    }

    @Test void deniedSnapshotDoesNotLockAnyObjects() {
        var jdbc=new Queries(0,List.of(),List.of());
        var result=jdbc.repository().searchAuthorized(authorization("role-approval.list","platform",new Constant(true),true),null,null,null,PageRequest.of(0,20));
        assertTrue(result.isEmpty());assertEquals(0,result.getTotalElements());assertEquals(2,jdbc.calls.size());
        assertTrue(jdbc.calls.getFirst().sql.contains("IS FALSE"));
    }

    @ParameterizedTest @ValueSource(ints={0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25})
    void changedOutputPolicyScopeOrRelatedFactRejectsEntirePage(int column) {
        var candidate=row(5);var current=candidate.clone();current[column]=column==0?6L:"changed";
        var jdbc=new Queries(1,Collections.singletonList(candidate),Collections.singletonList(current));
        assertThrows(OptimisticLockingFailureException.class,()->jdbc.repository().searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(0,1)));
    }

    @Test void missingOrNoLongerAllowedCurrentRowRejectsEntirePage() {
        var jdbc=new Queries(1,Collections.singletonList(row(5)),List.of());
        assertThrows(OptimisticLockingFailureException.class,()->jdbc.repository().searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(0,1)));
    }

    @Test void duplicateOrUnexpectedCurrentIdsCannotReplaceTheSelectedRows() {
        var jdbc=new Queries(2,List.of(row(5),row(6)),List.of(row(5),row(5)));
        assertThrows(OptimisticLockingFailureException.class,()->jdbc.repository().searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(0,2)));
    }

    @Test void owningTransactionAndBoundedSortAndResourceAreRequiredBeforeSql() {
        var jdbc=new Queries(0,List.of(),List.of());var repository=jdbc.repository();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThrows(IllegalStateException.class,()->repository.searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(0,1)));
        TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertThrows(IllegalStateException.class,()->repository.searchAuthorized(listAuthorization(),null,null,null,PageRequest.of(0,1)));
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        for(Pageable page:List.of(Pageable.unpaged(),PageRequest.of(0,201),PageRequest.of(Integer.MAX_VALUE,2),PageRequest.of(0,1,Sort.by("unknown"))))
            assertThrows(IllegalArgumentException.class,()->repository.searchAuthorized(listAuthorization(),null,null,null,page));
        assertThrows(IllegalArgumentException.class,()->repository.searchAuthorized(listAuthorization(),3L,null,null,PageRequest.of(0,1)));
        assertTrue(jdbc.calls.isEmpty());
    }

    private static final class QueryCall {
        final String sql;final Map<String,Object> parameters=new LinkedHashMap<>();final Map<String,Class<?>> scalars=new LinkedHashMap<>();
        QueryCall(String sql){this.sql=sql;}
    }
    private static final class Queries {
        final long total;final List<Object[]> candidates,current;final List<QueryCall> calls=new ArrayList<>();
        Queries(long total,List<Object[]> candidates,List<Object[]> current){this.total=total;this.candidates=candidates;this.current=current;}
        PlatformRoleAssignmentRequestQueryImpl repository(){
            var em=(EntityManager)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{EntityManager.class},(proxy,method,args)->{
                if(method.getName().equals("createNativeQuery"))return query((String)args[0]);
                throw new AssertionError("Unexpected EntityManager operation: "+method.getName());
            });
            return new PlatformRoleAssignmentRequestQueryImpl(em,REGISTRY);
        }
        Object query(String sql){
            var call=new QueryCall(sql);calls.add(call);
            return Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{NativeQuery.class},(proxy,method,args)->switch(method.getName()){
                case "unwrap" -> proxy;
                case "setParameter" -> {call.parameters.put((String)args[0],args[1]);yield proxy;}
                case "addScalar" -> {call.scalars.put((String)args[0],(Class<?>)args[1]);yield proxy;}
                case "getSingleResult" -> total;
                case "getResultList" -> sql.contains("FOR SHARE")?current:candidates;
                case "toString" -> sql;
                default -> throw new AssertionError("Unexpected native query operation: "+method.getName());
            });
        }
    }
}
