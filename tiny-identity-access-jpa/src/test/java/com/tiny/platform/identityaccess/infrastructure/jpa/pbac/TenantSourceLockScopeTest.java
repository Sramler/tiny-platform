package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class TenantSourceLockScopeTest {
    @Test void onlySubjectAncestorsAndTheirSourcesAreLocked() throws Exception {
        var db=new Graph(false);assertEquals(Set.of(7L,9L),fence(db).lockSources(1481,3));
        assertEquals(Set.of(7L,9L),db.roles);assertEquals(Set.of(7L,9L),db.bindings);assertEquals(Set.of(71L),db.permissions);
        assertTrue(db.statements.stream().filter(sql->sql.contains("FOR SHARE")).allMatch(sql->sql.contains("=?")));
        assertTrue(db.statements.stream().anyMatch(sql->sql.contains("c.revision,a.receipt_id")));
    }
    @Test void newAncestorRejectsBeforeAuthorityRead() throws Exception {
        var db=new Graph(true);assertThrows(JdbcTenantRoleGrantFence.SourceRejected.class,()->fence(db).lockSources(1481,3));assertTrue(db.bindings.isEmpty());
    }
    @Test void changedAssignmentOutsideHeldClosureIsRejected(){
        assertThrows(JdbcTenantRoleGrantFence.SourceRejected.class,()->JdbcTenantRoleGrantFence.requireCurrentRoots(Set.of(7L,9L),List.of(11L)));
        assertDoesNotThrow(()->JdbcTenantRoleGrantFence.requireCurrentRoots(Set.of(7L,9L),List.of(9L)));
    }
    @Test void noAssignmentDoesNotLockTenantRoleCatalog() throws Exception {
        var db=new Graph(false){@Override public <T>List<T> queryForList(String sql,Class<T>type,Object...args){assertTrue(sql.contains("principal_id=?"));return List.of();}};
        assertTrue(fence(db).lockSources(1481,3).isEmpty());assertTrue(db.roles.isEmpty());
    }
    private static JdbcTenantRoleGrantFence fence(JdbcTemplate db)throws Exception{
        var result=new JdbcTenantRoleGrantFence(new DriverManagerDataSource(),ZoneOffset.UTC,Clock.systemUTC());var field=JdbcTenantRoleGrantFence.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(result,db);return result;
    }
    private static class Graph extends JdbcTemplate{
        final boolean drift;final Set<Long>roles=new HashSet<>(),bindings=new HashSet<>(),permissions=new HashSet<>();final List<String>statements=new ArrayList<>();
        Graph(boolean drift){this.drift=drift;}
        @Override public <T>List<T> queryForList(String sql,Class<T>type,Object...args){
            statements.add(sql);List<Long> values;
            if(sql.contains("FROM role_assignment")){assertEquals(1481L,((Number)args[1]).longValue());assertEquals(3L,((Number)args[0]).longValue());values=List.of(7L);}
            else if(sql.contains("FROM role_hierarchy")){assertEquals(3L,((Number)args[0]).longValue());long id=((Number)args[1]).longValue();values=id==7?List.of(drift&&sql.contains("FOR SHARE")?99L:9L):List.of();}
            else if(sql.startsWith("SELECT permission_id")){long id=((Number)args[0]).longValue();bindings.add(id);values=id==7?List.of(71L):List.of();}
            else if(sql.contains("FROM permission")){long id=((Number)args[0]).longValue();permissions.add(id);values=List.of(id);}
            else throw new AssertionError(sql);
            return values.stream().map(type::cast).toList();
        }
        @Override public List<Map<String,Object>>queryForList(String sql,Object...args){
            statements.add(sql);long id=((Number)args[0]).longValue();
            if(sql.contains("id,description")){assertTrue(bindings.isEmpty());roles.add(id);return List.of(Map.of("id",id));}
            assertTrue(sql.contains("c.revision,a.receipt_id"));return List.of();
        }
    }
}
