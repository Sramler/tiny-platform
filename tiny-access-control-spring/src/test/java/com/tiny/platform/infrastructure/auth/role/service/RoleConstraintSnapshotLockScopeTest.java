package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.infrastructure.auth.role.domain.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Actual snapshot reader with controlled SQL transport; lock SQL and discovery races are observable. */
class RoleConstraintSnapshotLockScopeTest {
    @Test void assignmentLoadsOnlyItsClosureAndApplicableConstraintRanges(){
        var f=new Fixture();var snapshot=f.run(()->f.reader.read(21L,List.of(42L)));
        assertEquals(List.of(42L,43L),f.roleOrder);assertEquals(1,snapshot.hierarchy().size());assertEquals(1,snapshot.mutex().size());assertEquals(1,snapshot.prerequisites().size());assertEquals(1,snapshot.cardinality().size());
        assertTrue(f.sql.stream().allMatch(sql->sql.contains("child_role_id=?")||sql.contains("left_role_id=?")||sql.contains("role_id=?")||sql.contains("id=?")));
        assertEquals(1,f.prerequisiteRoots.size());assertEquals(42L,f.prerequisiteRoots.getFirst());
        assertTrue(f.sql.stream().filter(sql->sql.contains("role_mutex")).allMatch(sql->sql.contains("right_role_id IN (?,?)")&&sql.endsWith("FOR SHARE")));
    }
    @Test void constraintMutationLocksEndpointsBeforeRangesInSortedClosureOrder(){
        var f=new Fixture();f.run(()->f.reader.readForMutation(21L,List.of(44L,42L)));
        assertEquals(List.of(42L,43L,44L),f.roleOrder);
        var roleLocks=f.sql.stream().filter(sql->sql.startsWith("SELECT id,description FROM role ")).toList();
        assertTrue(roleLocks.get(0).endsWith("FOR UPDATE"));assertTrue(roleLocks.get(1).endsWith("FOR SHARE"));assertTrue(roleLocks.get(2).endsWith("FOR UPDATE"));
        int lastRole=f.sql.lastIndexOf(roleLocks.getLast());int firstCurrentEdge=java.util.stream.IntStream.range(0,f.sql.size()).filter(index->f.sql.get(index).contains("role_hierarchy WHERE")&&f.sql.get(index).endsWith("FOR SHARE")).findFirst().orElseThrow();
        assertTrue(lastRole<firstCurrentEdge);
    }
    @Test void concurrentNewParentOutsidePlanRejectsBeforeConstraintUse() throws Exception{
        var f=new Fixture();var planned=new CountDownLatch(1);var changed=new CountDownLatch(1);f.beforeCurrent=()->{planned.countDown();try{assertTrue(changed.await(5,TimeUnit.SECONDS));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}};
        try(var pool=Executors.newSingleThreadExecutor()){
            var mutation=pool.submit(()->{assertTrue(planned.await(5,TimeUnit.SECONDS));f.currentParent=44;changed.countDown();return null;});
            assertEquals(409,assertThrows(ResponseStatusException.class,()->f.run(()->f.reader.read(21L,List.of(42L)))).getStatusCode().value());mutation.get(5,TimeUnit.SECONDS);
        }finally{changed.countDown();}
        assertTrue(f.sql.stream().noneMatch(sql->sql.contains("FROM role_mutex")||sql.contains("FROM role_cardinality")));
    }
    @Test void missingOrMovedPlannedRoleRejectsWholeTransaction(){
        var f=new Fixture();f.missingRole=43;
        assertEquals(409,assertThrows(ResponseStatusException.class,()->f.run(()->f.reader.read(21L,List.of(42L)))).getStatusCode().value());
        assertTrue(f.sql.stream().noneMatch(sql->sql.contains("FROM role_mutex")));
    }
    @Test void explicitRootsAndTransactionAreMandatory(){var f=new Fixture();assertThrows(IllegalStateException.class,()->f.reader.read(21L,List.of(42L)));assertThrows(IllegalArgumentException.class,()->f.run(()->f.reader.read(21L,List.of())));verifyNoInteractions(f.jdbc);}
    static final class Fixture{
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final JdbcRoleConstraintSnapshotReader reader=new JdbcRoleConstraintSnapshotReader(mock(DataSource.class));
        final List<String> sql=new ArrayList<>();final List<Long> roleOrder=new ArrayList<>();final List<Long> prerequisiteRoots=new ArrayList<>();volatile long currentParent=43;long missingRole;Runnable beforeCurrent=()->{};final TransactionTemplate tx;
        @SuppressWarnings("unchecked") Fixture(){
            ReflectionTestUtils.setField(reader,"jdbc",jdbc);tx=new TransactionTemplate(new AbstractPlatformTransactionManager(){protected Object doGetTransaction(){return new Object();}protected void doBegin(Object t,TransactionDefinition d){}protected void doCommit(DefaultTransactionStatus s){}protected void doRollback(DefaultTransactionStatus s){}});tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{String query=call.getArgument(0);sql.add(query);Long id=call.getArgument(1);roleOrder.add(id);assertEquals(Long.valueOf(21L),call.<Long>getArgument(2));return id==missingRole?List.of():List.of(Map.of("id",id));});
            when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{String query=call.getArgument(0);sql.add(query);assertEquals(Long.valueOf(21L),call.<Long>getArgument(2));Long role=call.getArgument(3);
                if(query.contains("FROM role_hierarchy")){if(role!=42)return List.of();if(query.endsWith("FOR SHARE"))beforeCurrent.run();var row=new RoleHierarchy();row.setChildRoleId(42L);row.setParentRoleId(query.endsWith("FOR SHARE")?currentParent:43L);return List.of(row);}
                if(query.contains("FROM role_mutex")&&role==42){var row=new RoleMutex();row.setLeftRoleId(42L);row.setRightRoleId(43L);return List.of(row);}
                if(query.contains("FROM role_prerequisite")){prerequisiteRoots.add(role);if(role==42){var row=new RolePrerequisite();row.setRoleId(role);row.setRequiredRoleId(50L);return List.of(row);}}
                if(query.contains("FROM role_cardinality")&&role==43){var row=new RoleCardinality();row.setRoleId(role);row.setScopeType("TENANT");row.setMaxAssignments(2);return List.of(row);}return List.of();});
        }
        <T>T run(java.util.function.Supplier<T> action){return tx.execute(status->action.get());}
    }
}
