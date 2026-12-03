package com.tiny.platform.infrastructure.scheduling.delegation;

import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real InnoDB fencing and rollback; separate from the production identity/PDP integration gate. */
class SchedulingLeaseMySqlIT {
    private JdbcTemplate admin,jdbc;
    private String database;
    private TransactionTemplate tx;
    private JdbcSchedulingExecutionLeaseStore leases;
    private final MutableClock clock=new MutableClock();
    private final UUID delegation=UUID.randomUUID();
    @BeforeEach void prepare(){
        String password=System.getenv("DB_PASSWORD");
        if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));
        database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        var source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);
        jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE scheduling_execution_lease(instance_id BIGINT PRIMARY KEY,delegation_id CHAR(36) NOT NULL,workload_principal VARCHAR(128) NOT NULL,worker_id VARCHAR(128) NOT NULL,epoch BIGINT NOT NULL,valid_until_micros BIGINT NOT NULL,input_hash CHAR(64) NOT NULL) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE protected_result(instance_id BIGINT PRIMARY KEY,result_value VARCHAR(64)) ENGINE=InnoDB");
        leases=new JdbcSchedulingExecutionLeaseStore(source,clock);
    }
    @AfterEach void cleanup(){if(database!=null)admin.execute("DROP DATABASE `"+database+"`");}
    private SchedulingExecutionLease claim(String worker){return tx.execute(s->leases.claim(1,delegation,"registered-worker",worker,"a".repeat(64),Duration.ofSeconds(10)));}
    @Test void supersededWorkerCannotPersistAndEpochSurvivesRelease(){
        var first=claim("node-a");
        assertThrows(SecurityException.class,()->claim("node-b"));
        clock.now=clock.now.plusSeconds(11);var second=claim("node-b");
        assertTrue(second.epoch()>first.epoch());
        assertThrows(SecurityException.class,()->tx.executeWithoutResult(s->{leases.requireCurrent(first);jdbc.update("INSERT INTO protected_result VALUES(1,'stale')");}));
        tx.executeWithoutResult(s->{leases.requireCurrent(second);jdbc.update("INSERT INTO protected_result VALUES(1,'current')");leases.release(second);});
        var third=claim("node-c");assertTrue(third.epoch()>second.epoch());
        assertEquals("current",jdbc.queryForObject("SELECT result_value FROM protected_result",String.class));
    }
    @Test void expiryDuringMutationRollsBackBusinessWrite(){
        var lease=claim("node-a");
        assertThrows(SecurityException.class,()->tx.executeWithoutResult(s->{leases.requireCurrent(lease);jdbc.update("INSERT INTO protected_result VALUES(1,'late')");clock.now=clock.now.plusSeconds(10);leases.requireCurrent(lease);}));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM protected_result",Integer.class));
        assertThrows(IllegalStateException.class,()->leases.requireCurrent(lease));
    }
    private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
    private static final class MutableClock extends Clock {
        Instant now=Instant.parse("2026-10-08T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}
    }
}
