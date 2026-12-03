package com.tiny.platform.infrastructure.auth.role.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import jakarta.persistence.EntityManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Explicit shared-dev SQL/lock smoke using the production repository and Hibernate scalar mapping.
 * RUN_PLATFORM_APPROVAL_QUERY_READ_ONLY_MYSQL_IT=1, DB_NAME=tiny_web, DB_SERVER_UUID and DB_PASSWORD
 * are required; only loopback hosts are accepted. Changelog 515 must already be installed.
 * No schema generation, fixtures, DML, role/account changes or business endpoints. Every connection
 * rolls back. TRUE/deny test grants exercise SQL mechanics, not a real user's source fence/PEP.
 * Empty scopes report missing nonempty lock evidence instead of passing it off as exercised.
 */
@EnabledIfEnvironmentVariable(named="RUN_PLATFORM_APPROVAL_QUERY_READ_ONLY_MYSQL_IT",matches="1")
class PlatformRoleAssignmentRequestQueryReadOnlyMySqlIT {
    private static final String SERVER="dc67ad14-9914-11f0-8286-9863279b9310";
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static LocalContainerEntityManagerFactoryBean factory;
    private static EntityManager entityManager;
    private static TransactionTemplate transaction;
    private static final List<String> sqlStatements=new ArrayList<>();

    @BeforeAll static void connectToExplicitExistingDevDatabase() {
        assertEquals("tiny_web",required("DB_NAME"));assertEquals(SERVER,required("DB_SERVER_UUID"));
        String host=environment("DB_HOST","127.0.0.1"),port=environment("DB_PORT","3306");
        assertTrue(Set.of("127.0.0.1","localhost","::1").contains(host));assertTrue(port.matches("[0-9]{1,5}"));
        dataSource=new DriverManagerDataSource("jdbc:mysql://"+(host.equals("::1")?"[::1]":host)+":"+port
            +"/tiny_web?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&connectTimeout=3000&socketTimeout=10000",
            environment("DB_USER","root"),required("DB_PASSWORD"));
        jdbc=new JdbcTemplate(dataSource);jdbc.setQueryTimeout(5);
        var target=jdbc.queryForMap("SELECT DATABASE() AS database_name,@@server_uuid AS server_uuid");
        assertEquals("tiny_web",target.get("database_name"));assertEquals(SERVER,target.get("server_uuid"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
            +"AND table_name='platform_role_assignment_request' AND column_name IN ('target_assignment_id','target_assignment_revision')",Integer.class),
            "Production changelog 515 must be applied before this read-only acceptance");
        factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(dataSource);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(PlatformRoleAssignmentRequest.class.getName()));
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none","jakarta.persistence.schema-generation.database.action","none",
            "hibernate.show_sql",false,"hibernate.jdbc.time_zone","UTC","hibernate.session_factory.statement_inspector",(StatementInspector)sql->{
                assertTrue(sql.stripLeading().toUpperCase(Locale.ROOT).startsWith("SELECT "),"No non-SELECT production statement is permitted");
                sqlStatements.add(sql);return sql;
            }));
        factory.afterPropertiesSet();
        var emf=Objects.requireNonNull(factory.getObject());entityManager=SharedEntityManagerCreator.createSharedEntityManager(emf);
        transaction=new TransactionTemplate(new JpaTransactionManager(emf));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(15);
    }

    @AfterAll static void close() {if(factory!=null)factory.destroy();}

    @Test void nonemptyPageLocksOnlyReturnedRequestAndItsDirectRelations() throws Exception {
        inspect("selected-page",PageRequest.of(0,1,Sort.by(Sort.Order.desc("requestedAt"))),false,true);
    }
    @Test void farOffsetPageHasSnapshotCountAndNoRecordLocks() throws Exception {
        inspect("large-offset",PageRequest.of(1_000_000,1),false,false);
    }
    @Test void explicitDenyHasNoCountNoRowsAndNoRecordLocks() throws Exception {
        inspect("explicit-deny",PageRequest.of(0,1),true,false);
    }

    @Test void selectedRequestHeldByWriterRejectsPageWithoutWaiting() throws SQLException {
        try (Connection writer = dataSource.getConnection()) {
            writer.setAutoCommit(false);
            try (var statement = writer.prepareStatement(
                    "SELECT id FROM platform_role_assignment_request WHERE id=(SELECT MAX(id) FROM platform_role_assignment_request) FOR UPDATE NOWAIT");
                 var rows = statement.executeQuery()) {
                assertTrue(rows.next(), "A nonempty approval fixture is required");
                long id = rows.getLong(1);
                assertThrows(org.springframework.dao.OptimisticLockingFailureException.class,
                    () -> transaction.executeWithoutResult(status -> {
                        var repository = new PlatformRoleAssignmentRequestQueryImpl(entityManager,
                            PlatformRoleAssignmentRequestQueryImplTest.REGISTRY);
                        var authorization = PlatformRoleAssignmentRequestQueryImplTest.authorization(
                            "role-approval.detail", Long.toString(id), new Constant(true), false);
                        repository.searchAuthorized(authorization, id, null, null, PageRequest.of(0, 1));
                    }));
            } finally {
                writer.rollback();
            }
        }
    }

    private void inspect(String name,PageRequest page,boolean deny,boolean probeLocks) throws Exception {
        var report=new ArrayList<String>();
        report.add("database=tiny_web, serverUuid="+SERVER+", case="+name);
        report.add("Technical production SQL/Hibernate smoke only; no endpoint/user authorization claim; SELECT only, rollback always");
        try {
            transaction.executeWithoutResult(status->{
                try {
                    sqlStatements.clear();
                    var repository=new PlatformRoleAssignmentRequestQueryImpl(entityManager,PlatformRoleAssignmentRequestQueryImplTest.REGISTRY);
                    var authorization=PlatformRoleAssignmentRequestQueryImplTest.authorization("role-approval.list","platform",new Constant(true),deny);
                    var result=repository.searchAuthorized(authorization,null,null,null,page);
                    report.add("snapshotCount="+result.getTotalElements()+", returned="+result.getNumberOfElements());
                    assertTrue(result.getNumberOfElements()<=1);
                    if(deny)assertEquals(0,result.getTotalElements());
                    if(!probeLocks)assertTrue(result.isEmpty());
                    var productionSql=List.copyOf(sqlStatements);
                    assertEquals(result.isEmpty()?2:3,productionSql.size());
                    assertFalse(productionSql.get(0).contains("FOR SHARE"));assertFalse(productionSql.get(1).contains("FOR SHARE"));
                    assertEquals(((Number)entityManager.createNativeQuery("SELECT CONNECTION_ID()").getSingleResult()).longValue(),
                        jdbc.queryForObject("SELECT CONNECTION_ID()",Long.class),"Lock evidence must use the actual repository connection");
                    var locks=jdbc.queryForList("SELECT l.OBJECT_NAME,l.INDEX_NAME,l.LOCK_TYPE,l.LOCK_MODE,COUNT(*) AS lock_count "
                        +"FROM performance_schema.data_locks l JOIN performance_schema.threads th ON th.THREAD_ID=l.THREAD_ID "
                        +"WHERE th.PROCESSLIST_ID=CONNECTION_ID() AND l.OBJECT_SCHEMA=DATABASE() "
                        +"GROUP BY l.OBJECT_NAME,l.INDEX_NAME,l.LOCK_TYPE,l.LOCK_MODE");
                    report.add("Current connection lock footprint; no object IDs or business field values:");locks.forEach(row->report.add(row.toString()));
                    long records=locks.stream().filter(row->"RECORD".equals(row.get("LOCK_TYPE")))
                        .mapToLong(row->((Number)row.get("lock_count")).longValue()).sum();
                    if(result.isEmpty()) {
                        assertEquals(0,records);report.add("EMPTY: nonempty current-row/related-row locking NOT EXERCISED; count/predicate/zero-lock checks only");
                    } else {
                        // One request, role and user, plus at most a unique-key and clustered
                        // record for each of the two optional platform profile rows.
                        var expectedIndexes = Map.of(
                            "platform_role_assignment_request", Set.of("PRIMARY"),
                            "role", Set.of("PRIMARY"), "user", Set.of("PRIMARY"),
                            "platform_user_profile", Set.of("uk_platform_user_profile_user", "PRIMARY"),
                            "user_scope_profile", Set.of("uk_user_scope_profile", "GEN_CLUST_INDEX")
                        );
                        assertTrue(records >= 1 && records <= 7, "Unbounded approval display locks: " + locks);
                        locks.stream().filter(row -> "RECORD".equals(row.get("LOCK_TYPE"))).forEach(row -> {
                            assertEquals(1L, ((Number) row.get("lock_count")).longValue());
                            assertTrue(expectedIndexes.getOrDefault(row.get("OBJECT_NAME"), Set.of())
                                .contains(row.get("INDEX_NAME")), "Unexpected record lock: " + row);
                        });
                        long selected=result.getContent().getFirst().getId();
                        String current=productionSql.get(2);
                        assertTrue(current.startsWith("SELECT STRAIGHT_JOIN "));assertFalse(current.contains("OFFSET"));
                        assertEquals(1,current.chars().filter(c->c=='?').count(),"Constant technical policy has only one selected-ID parameter");
                        var plan=jdbc.queryForList("EXPLAIN FORMAT=TRADITIONAL "+current,selected);
                        report.add("EXPLAIN actual production current-read SQL (ID value omitted): "+current);plan.forEach(row->report.add(row.toString()));
                        var base=plan.stream().filter(row->"req".equals(row.get("table"))).toList();assertEquals(1,base.size());
                        assertEquals("PRIMARY",base.getFirst().get("key"));
                        assertTrue(Set.of("const","eq_ref","ref","range").contains(base.getFirst().get("type")));
                        if(probeLocks) {
                            assertThrows(SQLException.class,()->lockFromAnotherConnection(selected,true),"Selected request must stay protected until owning rollback");
                            var others=jdbc.queryForList("SELECT id FROM platform_role_assignment_request WHERE id<>? ORDER BY id LIMIT 1",Long.class,selected);
                            if(others.isEmpty())report.add("No second request exists: unrelated-row concurrency NOT EXERCISED");
                            else {lockFromAnotherConnection(others.getFirst(),false);report.add("Selected request conflicts; another existing request locks immediately on a separate connection; both probes rollback");}
                        }
                    }
                } catch(SQLException failure) {throw new IllegalStateException("Read-only lock probe failed",failure);}
                finally {status.setRollbackOnly();}
            });
        } finally {
            var directory=Path.of("target","surefire-reports");Files.createDirectories(directory);
            Files.write(directory.resolve("platform-approval-query-readonly-"+name+".txt"),report);
        }
    }

    private static void lockFromAnotherConnection(long id,boolean expectBlocked) throws SQLException {
        try(Connection connection=dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try(var statement=connection.prepareStatement("SELECT id FROM platform_role_assignment_request FORCE INDEX (PRIMARY) WHERE id=? FOR UPDATE NOWAIT")) {
                statement.setQueryTimeout(3);statement.setLong(1,id);
                try(var rows=statement.executeQuery()){assertTrue(rows.next());assertEquals(id,rows.getLong(1));}
                assertFalse(expectBlocked,"Selected request unexpectedly lost its current lock");
            } catch(SQLException failure) {
                if(expectBlocked)assertEquals(3572,failure.getErrorCode(),"Expected MySQL NOWAIT conflict, not a connection/query failure");
                throw failure;
            } finally {connection.rollback();}
        }
    }
    private static String required(String name) {var value=System.getenv(name);assertNotNull(value,name+" required");assertFalse(value.isBlank(),name+" required");return value;}
    private static String environment(String name,String fallback) {var value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
}
