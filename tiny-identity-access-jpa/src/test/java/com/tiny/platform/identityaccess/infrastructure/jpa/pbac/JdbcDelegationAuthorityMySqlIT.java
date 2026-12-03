package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class JdbcDelegationAuthorityMySqlIT {
    private final Instant now=Instant.parse("2026-10-08T00:00:00Z");
    private final List<DelegationAuthority.Binding> bindings=List.of(new DelegationAuthority.Binding(10,"TENANT",20L,"scheduling:task:execute","task","30","1","a".repeat(64)));
    private JdbcTemplate admin,jdbc;
    private String database;
    private TransactionTemplate transaction;
    private JdbcDelegationAuthority authority;
    private DriverManagerDataSource source;
    private boolean originalActive=true;
    private int derivedCalls;
    private class Current implements DelegationAuthority.CurrentAuthority {
        @Override public DelegationAuthority.Evidence capture(List<DelegationAuthority.Binding> claims,String workload) {
            return new DelegationAuthority.Evidence("original-assignment:1:generation:1","strong-1",now.minusSeconds(60),now.plusSeconds(300),now.plusSeconds(300));
        }
        @Override public DelegationAuthority.Evidence captureSchedule(List<DelegationAuthority.Binding> claims,Instant consentUntil,String workload) {
            if(!"registered-worker".equals(workload))throw new IllegalStateException("Unregistered consent workload");
            return new DelegationAuthority.Evidence("original-assignment:1:generation:1","strong-1",now.minusSeconds(60),now.plusSeconds(300),consentUntil,DelegationAuthority.Purpose.AUTO_SCHEDULE,consentUntil);
        }
        @Override public void validateScheduleSubmission(List<DelegationAuthority.Binding> claims,DelegationAuthority.Evidence evidence,String workload) {
            if(!"registered-worker".equals(workload))throw new IllegalStateException("Different schedule workload");
            validateSubmission(claims,evidence,workload);
        }
        @Override public void validateSubmission(List<DelegationAuthority.Binding> claims,DelegationAuthority.Evidence evidence,String workload) {
            if(!originalActive) throw new IllegalStateException("Original source revoked");
        }
        @Override public void validateDerived(List<DelegationAuthority.Binding> parent,List<DelegationAuthority.Binding> child,DelegationAuthority.Evidence evidence,String workload) {
            derivedCalls++;validateSubmission(parent,evidence,workload);
            if(!parent.containsAll(child) || !"registered-worker".equals(workload)) throw new IllegalStateException("Uncovered delegation child");
        }
        @Override public void validate(List<DelegationAuthority.Binding> claims,DelegationAuthority.Evidence evidence,String workload,DelegationAuthority.Stage stage) {
            validateSubmission(claims,evidence,workload);
            if(!"registered-worker".equals(workload)) throw new IllegalStateException("Unregistered workload");
        }
    }
    @BeforeEach void prepare() {
        String password=System.getenv("DB_PASSWORD");
        if(password==null || password.isBlank()) throw new IllegalStateException("DB_PASSWORD required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));
        database="tp_pbac_"+UUID.randomUUID().toString().replace("-",""); admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);
        jdbc=new JdbcTemplate(source); transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE pbac_delegation(id CHAR(36) PRIMARY KEY,command_id CHAR(36) NOT NULL UNIQUE,parent_id CHAR(36),source_proof MEDIUMTEXT NOT NULL,token_security_version VARCHAR(128) NOT NULL,token_not_before DATETIME(6),authenticated_until DATETIME(6),expires_at DATETIME(6),created_at DATETIME(6),delegation_purpose VARCHAR(16) NOT NULL DEFAULT 'INTERACTIVE',consent_until DATETIME(6))");
        jdbc.execute("CREATE TABLE pbac_delegation_claim(delegation_id CHAR(36),position_no INT,subject_id BIGINT,scope_type VARCHAR(16),scope_id BIGINT,action_code VARCHAR(128),resource_type VARCHAR(64),resource_id VARCHAR(128),resource_revision VARCHAR(19),input_hash CHAR(64),PRIMARY KEY(delegation_id,position_no),FOREIGN KEY(delegation_id) REFERENCES pbac_delegation(id))");
        authority=new JdbcDelegationAuthority(source,new Current(),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);
    }
    @AfterEach void cleanup() { if(database!=null) admin.execute("DROP DATABASE `"+database+"`"); }
    @Test void retryKeepsOriginalAndRejectsReplacementSource() {
        var command=UUID.randomUUID(); var captured=transaction.execute(s->authority.capture(bindings,command,"registered-worker"));
        assertEquals(captured,transaction.execute(s->authority.capture(bindings,command,"registered-worker")));
        originalActive=false;
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.capture(bindings,command,"registered-worker")));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.revalidate(captured.id(),bindings,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT)));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
    }
    @Test void currentBindingAndRegisteredWorkloadRequiredAtCommit() {
        var captured=transaction.execute(s->authority.capture(bindings,UUID.randomUUID(),"registered-worker"));
        assertEquals(captured,transaction.execute(s->authority.revalidate(captured.id(),bindings,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT)));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.revalidate(captured.id(),bindings,"random-worker",DelegationAuthority.Stage.CLAIM)));
        var changed=List.of(new DelegationAuthority.Binding(10,"TENANT",20L,"scheduling:task:execute","task","30","2","a".repeat(64)));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.revalidate(captured.id(),changed,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void derivationKeepsOriginalLifetimeAndCannotRecaptureOrWiden() {
        var parent=transaction.execute(s->authority.capture(bindings,UUID.randomUUID(),"registered-worker"));
        var command=UUID.randomUUID();
        var child=transaction.execute(s->authority.derive(parent.id(),bindings,command,"registered-worker"));
        assertEquals(parent.evidence(),child.evidence());
        assertEquals(child,transaction.execute(s->authority.derive(parent.id(),bindings,command,"registered-worker")));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.capture(bindings,command,"registered-worker")));
        originalActive=false;
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.derive(parent.id(),bindings,UUID.randomUUID(),"registered-worker")));
    }
    @Test void evidenceAndBusinessWriteRollbackTogether() {
        assertThrows(IllegalStateException.class,()->transaction.execute(s->{authority.capture(bindings,UUID.randomUUID(),"registered-worker");throw new IllegalStateException("Business failure");}));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
        assertThrows(IllegalStateException.class,()->authority.capture(bindings,UUID.randomUUID(),"registered-worker"));
    }
    @Test void batchManifestPreservesGroupOrderOriginalProofAndValidatesOnce() {
        var second=new DelegationAuthority.Binding(10,"TENANT",20L,"scheduling:task:execute","task","31","1","b".repeat(64));
        var third=new DelegationAuthority.Binding(10,"TENANT",20L,"scheduling:task:execute","task","32","1","c".repeat(64));
        var all=List.of(bindings.getFirst(),second,third);
        var parent=transaction.execute(s->authority.capture(all,UUID.randomUUID(),"registered-worker"));
        var groups=List.of(List.of(all.get(0),all.get(1)),List.of(all.get(2)));var command=UUID.randomUUID();
        var children=transaction.execute(s->authority.deriveBatch(parent.id(),groups,command,"registered-worker"));
        assertEquals(1,derivedCalls);assertEquals(2,children.size());
        for(var child:children)assertEquals(parent.evidence(),child.evidence());
        assertEquals(children,transaction.execute(s->authority.deriveBatch(parent.id(),groups,command,"registered-worker")));
        assertEquals(2,derivedCalls);
        var changedGrouping=List.of(List.of(all.get(0)),List.of(all.get(1),all.get(2)));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.deriveBatch(parent.id(),changedGrouping,command,"registered-worker")));
        originalActive=false;
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.deriveBatch(parent.id(),groups,command,"registered-worker")));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
    }
    @Test void batchDeniedRangeRollsBackManifestAndAllChildren() {
        var parent=transaction.execute(s->authority.capture(bindings,UUID.randomUUID(),"registered-worker"));
        var other=new DelegationAuthority.Binding(10,"TENANT",20L,"scheduling:task:execute","task","99","1","c".repeat(64));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->authority.deriveBatch(parent.id(),List.of(bindings,List.of(other)),UUID.randomUUID(),"registered-worker")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
    }
    @Test void explicitScheduleConsentOutlivesOriginalLoginWithoutExtendingItAndCannotRenewOnRetry() {
        var command=UUID.randomUUID();var until=now.plusSeconds(86400);
        var consent=transaction.execute(s->authority.captureScheduleConsent(bindings,command,until,"registered-worker"));
        assertEquals(now.plusSeconds(300),consent.evidence().authenticatedUntil());assertEquals(until,consent.evidence().expiresAt());
        var later=new JdbcDelegationAuthority(source,new Current(),Clock.fixed(now.plusSeconds(3600),ZoneOffset.UTC),ZoneOffset.UTC);
        assertEquals(consent,transaction.execute(s->later.revalidate(consent.id(),bindings,"registered-worker",DelegationAuthority.Stage.DISPATCH)));
        var derived=transaction.execute(s->later.derive(consent.id(),bindings,UUID.randomUUID(),"registered-worker"));assertEquals(consent.evidence(),derived.evidence());
        assertThrows(IllegalStateException.class,()->transaction.execute(s->later.capture(bindings,command,"registered-worker")));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->later.captureScheduleConsent(bindings,command,until.plusSeconds(1),"registered-worker")));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->later.captureScheduleConsent(bindings,command,until,"other-worker")));
        originalActive=false;
        assertThrows(IllegalStateException.class,()->transaction.execute(s->later.revalidate(consent.id(),bindings,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void consentExpiryMaximumAndFreshIssuanceRemainRequired() {
        assertThrows(IllegalArgumentException.class,()->transaction.execute(s->authority.captureScheduleConsent(bindings,UUID.randomUUID(),now.plusSeconds(31*86400L),"registered-worker")));
        var command=UUID.randomUUID();var until=now.plusSeconds(86400);
        var consent=transaction.execute(s->authority.captureScheduleConsent(bindings,command,until,"registered-worker"));
        var expired=new JdbcDelegationAuthority(source,new Current(),Clock.fixed(until,ZoneOffset.UTC),ZoneOffset.UTC);
        assertThrows(IllegalStateException.class,()->transaction.execute(s->expired.revalidate(consent.id(),bindings,"registered-worker",DelegationAuthority.Stage.DISPATCH)));
        var oldLogin=new JdbcDelegationAuthority(source,new Current(),Clock.fixed(now.plusSeconds(3600),ZoneOffset.UTC),ZoneOffset.UTC);
        assertThrows(IllegalStateException.class,()->transaction.execute(s->oldLogin.captureScheduleConsent(bindings,UUID.randomUUID(),until,"registered-worker")));
    }
    private static String env(String key,String fallback) {var value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
