package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class PlatformSourceLockScopeTest {
    @Test void locksOnlyActorClosureAndItsSourcesIncludingMissingRanges() throws Exception {
        var db = new Graph(false);
        assertEquals(Set.of(7L, 9L), fence(db).lockSources(1481));
        assertTrue(db.sql.stream().filter(s -> s.contains("FOR SHARE")).allMatch(s -> s.contains("=?") || s.contains("JSON_TABLE(?,")),
            "No scope-wide platform lock is allowed");
        assertEquals(Set.of(7L, 9L), db.roleLocks);
        assertEquals(Set.of(7L, 9L), db.bindingLocks);
        assertEquals(List.of("[71,72,91]"), db.permissionBatches);
        assertTrue(db.sql.stream().anyMatch(s -> s.contains("LEFT JOIN pbac_source_authorization")));
    }
    @Test void newAncestorDuringDiscoveryIsRejectedBeforeReadingAuthority() throws Exception {
        var db = new Graph(true);
        assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class, () -> fence(db).lockSources(1481));
        assertTrue(db.bindingLocks.isEmpty());
    }
    @Test void emptyActorDoesNotLockOtherSubjectsRoles() throws Exception {
        var db = new Graph(false) {
            @Override public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
                assertTrue(sql.contains("principal_id=?"));
                return List.of();
            }
        };
        assertTrue(fence(db).lockSources(1481).isEmpty());
        assertTrue(db.roleLocks.isEmpty());
    }
    @Test void relevantAssignmentBudgetStillRejectsBeforeLockingSources() throws Exception {
        var db = new Graph(false) {
            @Override public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
                assertTrue(sql.contains("principal_id=?"));
                return java.util.stream.LongStream.rangeClosed(1,10001).boxed().map(type::cast).toList();
            }
        };
        assertThrows(IllegalStateException.class, () -> fence(db).lockSources(1481));
        assertTrue(db.roleLocks.isEmpty());
    }
    private static JdbcPlatformRoleGrantFence fence(JdbcTemplate db) throws Exception {
        var fence = new JdbcPlatformRoleGrantFence(new org.springframework.jdbc.datasource.DriverManagerDataSource(), ZoneOffset.UTC, Clock.systemUTC());
        var field = JdbcPlatformRoleGrantFence.class.getDeclaredField("jdbc");
        field.setAccessible(true); field.set(fence, db); return fence;
    }
    private static class Graph extends JdbcTemplate {
        final boolean drift;
        final List<String> sql = new ArrayList<>();
        final Set<Long> roleLocks = new HashSet<>(), bindingLocks = new HashSet<>();
        final List<String> permissionBatches = new ArrayList<>();
        Graph(boolean drift) { this.drift = drift; }
        @Override public <T> List<T> queryForList(String statement, Class<T> type, Object... args) {
            sql.add(statement);
            if (statement.contains("JSON_TABLE(?,")) {
                assertTrue(statement.contains("STRAIGHT_JOIN permission p FORCE INDEX (PRIMARY) ON p.id=ids.id"));
                assertTrue(statement.contains("p.normalized_tenant_id=0 FOR SHARE OF p"));
                permissionBatches.add((String)args[0]);
                return List.of();
            }
            long id = ((Number) args[0]).longValue();
            List<Long> values;
            if (statement.contains("FROM role_assignment")) { assertEquals(1481, id); values = List.of(7L); }
            else if (statement.contains("FROM role_hierarchy")) {
                assertTrue(Set.of(7L, 9L).contains(id));
                values = id == 7 ? List.of(drift && statement.contains("FOR SHARE") ? 99L : 9L) : List.of();
            } else if (statement.startsWith("SELECT permission_id")) {
                bindingLocks.add(id); values = id == 7 ? List.of(71L, 72L) : List.of(72L, 91L);
            } else if (statement.startsWith("SELECT rp.id")) { values = id == 7 ? List.of(711L) : List.of(); }
            else throw new AssertionError(statement);
            return values.stream().map(type::cast).toList();
        }
        @Override public List<Map<String,Object>> queryForList(String statement, Object... args) {
            sql.add(statement); assertTrue(statement.contains("id,description"));
            long id = ((Number) args[0]).longValue(); roleLocks.add(id);
            assertTrue(bindingLocks.isEmpty(), "Clustered role locks precede source range locks");
            return List.of(Map.of("id", id));
        }
    }
}
