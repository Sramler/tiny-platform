package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real source-row protocol, JDBC transaction and controlled current/snapshot transport. */
class PlatformPublicationSourceLockScopeTest {
    @Test void twoOriginalPartiesLockOnlyTheirOwnClosuresInStableSubjectOrder() throws Exception {
        var f = new Fixture(false);
        f.tx.executeWithoutResult(status -> f.fence.lockSourceRows(List.of(8L, 7L, 8L)));
        assertEquals(List.of(7L, 8L), f.db.discovered);
        assertEquals(Set.of(70L, 80L), f.db.roles);
        assertEquals(Set.of(70L, 80L), f.db.bindings);
        assertTrue(f.db.sql.stream().allMatch(sql -> sql.contains("=?") || sql.contains("JSON_TABLE(?,")), "No all-platform table scan");
        assertTrue(f.db.sql.stream().noneMatch(sql -> sql.contains("FROM `user`") || sql.contains("user_auth_credential")),
            "The lock helper does not manufacture or borrow either party's authentication");
    }
    @Test void concurrentlyAssignedNewRootRejectsTheWholePublicationFence() throws Exception {
        var f = new Fixture(true);
        var rejected = assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,
            () -> f.tx.executeWithoutResult(status -> f.fence.lockSourceRows(List.of(8L, 7L))));
        assertTrue(rejected.getMessage().contains("assignments changed"));
        assertEquals(1,f.rollbacks);
        assertEquals(0,f.commits);
    }
    @Test void missingTransactionCannotReturnUnprotectedRows() throws Exception {
        var f = new Fixture(false);
        assertThrows(IllegalStateException.class, () -> f.fence.lockSourceRows(List.of(7L)));
        assertTrue(f.db.sql.isEmpty());
    }
    @Test void explicitBoundedSubjectSetIsMandatory() throws Exception {
        var f = new Fixture(false);
        assertThrows(IllegalArgumentException.class, () -> f.fence.lockSourceRows(List.of()));
        assertThrows(IllegalArgumentException.class, () -> f.fence.lockSourceRows(List.of(0L)));
        assertThrows(IllegalArgumentException.class, () -> f.fence.lockSourceRows(java.util.stream.LongStream.rangeClosed(1,33).boxed().toList()));
        assertTrue(f.db.sql.isEmpty());
    }
    private static final class Fixture {
        int rollbacks, commits;
        final java.sql.Connection connection = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)-> switch(method.getName()) {
            case "getAutoCommit" -> true;
            case "getTransactionIsolation" -> java.sql.Connection.TRANSACTION_REPEATABLE_READ;
            case "rollback" -> {rollbacks++;yield null;}
            case "commit" -> {commits++;yield null;}
            case "equals" -> proxy==args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            case "toString" -> "recording-connection";
            default -> method.getReturnType()==boolean.class?false:method.getReturnType()==int.class?0:null;
        });
        final Rows db;
        final JdbcPlatformRoleGrantFence fence;
        final TransactionTemplate tx;
        Fixture(boolean drift) throws Exception {
            var source = new org.springframework.jdbc.datasource.AbstractDataSource(){
                @Override public java.sql.Connection getConnection(){return connection;}
                @Override public java.sql.Connection getConnection(String username,String password){return connection;}
            };
            fence = new JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, Clock.systemUTC());
            db = new Rows(drift);
            var field = JdbcPlatformRoleGrantFence.class.getDeclaredField("jdbc");
            field.setAccessible(true); field.set(fence, db);
            tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        }
    }
    private static final class Rows extends JdbcTemplate {
        final boolean drift;
        final List<String> sql = new ArrayList<>();
        final List<Long> discovered = new ArrayList<>();
        final Set<Long> roles = new HashSet<>(), bindings = new HashSet<>();
        Rows(boolean drift) { this.drift = drift; }
        @Override public <T> List<T> queryForList(String statement, Class<T> type, Object... args) {
            sql.add(statement);
            if (statement.contains("JSON_TABLE(?,")) {
                assertTrue(List.of("[71]","[81]").contains(args[0]));
                return List.of();
            }
            long id = ((Number)args[0]).longValue(); List<Long> result;
            if(statement.contains("FROM role_assignment")) {
                if(!statement.contains("FOR SHARE")) discovered.add(id);
                result = List.of(drift && id==7 && statement.contains("FOR SHARE") ? 99L : id*10);
            } else if(statement.contains("FROM role_hierarchy")) result = List.of();
            else if(statement.startsWith("SELECT permission_id")) { bindings.add(id); result = List.of(id+1); }
            else if(statement.startsWith("SELECT rp.id")) result = List.of(id+2);
            else throw new AssertionError(statement);
            return result.stream().map(type::cast).toList();
        }
        @Override public List<Map<String,Object>> queryForList(String statement, Object... args) {
            sql.add(statement); assertTrue(statement.contains("id,description"));
            long id = ((Number)args[0]).longValue(); roles.add(id); return List.of(Map.of("id",id));
        }
    }
}
