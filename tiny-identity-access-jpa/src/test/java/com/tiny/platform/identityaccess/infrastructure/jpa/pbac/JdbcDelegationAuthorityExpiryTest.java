package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the production load/binding/lifetime order without a database or new authorization. */
class JdbcDelegationAuthorityExpiryTest {
    private static final Instant DEADLINE=Instant.parse("2026-11-09T09:00:00Z");
    private static final UUID ID=UUID.fromString("da6c183e-16ee-42c7-bf9b-f7dfe1ca736b");
    private static final List<DelegationAuthority.Binding> BINDINGS=List.of(
        new DelegationAuthority.Binding(10,"PLATFORM",null,"scheduling:task:execute","task","30","1","a".repeat(64)));

    @BeforeEach void begin() { TransactionSynchronizationManager.setActualTransactionActive(true); }
    @AfterEach void end() { TransactionSynchronizationManager.clear(); }

    @Test void fixedOriginalDeadlineIsTypedAtTheBoundaryForBothReadPaths() throws Exception {
        for(boolean facts:List.of(false,true)) {
            var fixture=new Fixture(DEADLINE,interactive());
            var failure=assertThrows(DelegationAuthority.OriginalDelegationExpired.class,()->fixture.run(facts,BINDINGS));
            assertEquals(ID,failure.delegationId());assertEquals(DEADLINE,failure.expiredAt());assertEquals(DEADLINE,failure.observedAt());
            assertEquals(2,fixture.db.lockedReads);assertEquals(0,fixture.current.validations);
        }
    }
    @Test void originalRemainsUsableImmediatelyBeforeItsDeadline() throws Exception {
        for(boolean facts:List.of(false,true)) {
            var fixture=new Fixture(DEADLINE.minusNanos(1),interactive());fixture.run(facts,BINDINGS);
            assertEquals(1,fixture.current.validations);
        }
    }
    @Test void expiryAfterCurrentSourceValidationStillRejectsCommit() throws Exception {
        for(boolean facts:List.of(false,true)) {
            var fixture=new Fixture(DEADLINE.minusNanos(1),interactive());fixture.current.advanceTo=DEADLINE;
            assertThrows(DelegationAuthority.OriginalDelegationExpired.class,()->fixture.run(facts,BINDINGS));
            assertEquals(1,fixture.current.validations);
        }
    }
    @Test void automaticConsentDoesNotBecomeExpiredWithItsOldInteractiveAuthentication() throws Exception {
        var evidence=new DelegationAuthority.Evidence("original","strong-1",DEADLINE.minusSeconds(600),
            DEADLINE.minusSeconds(300),DEADLINE,DelegationAuthority.Purpose.AUTO_SCHEDULE,DEADLINE);
        for(boolean facts:List.of(false,true)) {
            var fixture=new Fixture(DEADLINE.minusSeconds(10),evidence);fixture.run(facts,BINDINGS);
            assertEquals(1,fixture.current.validations);
            fixture.clock.now=DEADLINE;
            assertThrows(DelegationAuthority.OriginalDelegationExpired.class,()->fixture.run(facts,BINDINGS));
        }
    }
    @Test void changedBindingCannotBeClassifiedAsOriginalExpiryEvenWhenTimeHasPassed() throws Exception {
        var changed=List.of(new DelegationAuthority.Binding(10,"PLATFORM",null,"scheduling:task:execute","task","31","1","a".repeat(64)));
        for(boolean facts:List.of(false,true)) {
            var fixture=new Fixture(DEADLINE,interactive());
            var failure=assertThrows(DelegationAuthority.OriginalDelegationUnavailable.class,()->fixture.run(facts,changed));
            assertEquals(ID,failure.delegationId());assertEquals(DelegationAuthority.OriginalDelegationUnavailable.Reason.BINDING_CHANGED,failure.reason());
            assertEquals(2,fixture.db.lockedReads);assertEquals(0,fixture.current.validations);
        }
    }
    @Test void missingStoredEvidenceAndOrdinarySourceDenialAreNotTypedExpiry() throws Exception {
        for(boolean facts:List.of(false,true)) {
            var absent=new Fixture(DEADLINE,interactive());absent.db.missing=true;
            var missing=assertThrows(DelegationAuthority.OriginalDelegationUnavailable.class,()->absent.run(facts,BINDINGS));
            assertEquals(ID,missing.delegationId());assertEquals(DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND,missing.reason());
            assertEquals(1,absent.db.lockedReads);assertEquals(0,absent.current.validations);
        }
        var denied=new Fixture(DEADLINE.minusSeconds(10),interactive());denied.current.failure=new IllegalStateException("Delegation expired");
        assertSame(denied.current.failure,assertThrows(IllegalStateException.class,()->denied.run(false,BINDINGS)));
    }
    @Test void expiryProofCannotClaimAFutureFixedDeadline() {
        assertThrows(IllegalArgumentException.class,()->new DelegationAuthority.OriginalDelegationExpired(ID,DEADLINE,DEADLINE.minusNanos(1)));
    }

    @Test void submissionCoverageUsesExactStoredParentAndNeverIssuesProof()throws Exception {
        var fixture=new Fixture(DEADLINE.minusSeconds(10),interactive());
        fixture.authority.verifySubmissionCoverage(ID,BINDINGS,BINDINGS,"registered-worker");assertEquals(1,fixture.current.validations);
        assertEquals(3,fixture.db.lockedReads);
    }
    @Test void submissionCoverageRejectsChangedParentBeforeCurrentValidation()throws Exception {
        var fixture=new Fixture(DEADLINE.minusSeconds(10),interactive());
        var changed=List.of(new DelegationAuthority.Binding(10,"PLATFORM",null,"scheduling:task:execute","task","31","1","a".repeat(64)));
        assertThrows(DelegationAuthority.OriginalDelegationUnavailable.class,()->fixture.authority.verifySubmissionCoverage(ID,changed,BINDINGS,"registered-worker"));assertEquals(0,fixture.current.validations);
    }
    @Test void submissionCoverageRejectsCrossSubjectAndScope()throws Exception {
        for(var binding:List.of(new DelegationAuthority.Binding(11,"PLATFORM",null,"scheduling:task:execute","task","31","1","a".repeat(64)),new DelegationAuthority.Binding(10,"TENANT",1L,"scheduling:task:execute","task","31","1","a".repeat(64)))){
            var fixture=new Fixture(DEADLINE.minusSeconds(10),interactive());assertThrows(IllegalArgumentException.class,()->fixture.authority.verifySubmissionCoverage(ID,BINDINGS,List.of(binding),"registered-worker"));assertEquals(0,fixture.current.validations);
        }
    }
    @Test void submissionCoveragePropagatesCurrentDenialAndOriginalExpiry()throws Exception {
        var fixture=new Fixture(DEADLINE.minusSeconds(10),interactive());fixture.current.failure=new IllegalStateException("Current service object refused");
        assertSame(fixture.current.failure,assertThrows(IllegalStateException.class,()->fixture.authority.verifySubmissionCoverage(ID,BINDINGS,BINDINGS,"registered-worker")));
        var expired=new Fixture(DEADLINE,interactive());assertThrows(IllegalStateException.class,()->expired.authority.verifySubmissionCoverage(ID,BINDINGS,BINDINGS,"registered-worker"));assertEquals(0,expired.current.validations);
    }

    private static DelegationAuthority.Evidence interactive() {
        return new DelegationAuthority.Evidence("original","strong-1",DEADLINE.minusSeconds(600),DEADLINE,DEADLINE);
    }
    private static final class MutableClock extends Clock {
        Instant now;MutableClock(Instant now){this.now=now;}
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}
    }
    private static final class Current implements DelegationAuthority.CurrentAuthority,DelegatedExecutionFacts {
        final MutableClock clock;int validations;Instant advanceTo;RuntimeException failure;
        Current(MutableClock clock){this.clock=clock;}
        public DelegationAuthority.Evidence capture(List<DelegationAuthority.Binding> bindings,String workload){throw new AssertionError("No capture during revalidation");}
        public void validateSubmission(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Evidence evidence,String workload){validate(bindings,evidence,workload,DelegationAuthority.Stage.DISPATCH);}
        public void validateDerived(List<DelegationAuthority.Binding> parent,List<DelegationAuthority.Binding> child,DelegationAuthority.Evidence evidence,String workload){throw new AssertionError("No derivation");}
        public void validate(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Evidence evidence,String workload,DelegationAuthority.Stage stage){
            validations++;if(failure!=null)throw failure;if(advanceTo!=null)clock.now=advanceTo;
        }
        public Facts validateAndRead(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Evidence evidence,String workload,DelegationAuthority.Stage stage){
            validate(bindings,evidence,workload,stage);
            return new Facts(10,"PLATFORM",null,"UNKNOWN",evidence.authenticatedUntil(),evidence.expiresAt(),List.of());
        }
    }
    private static final class Stored extends JdbcTemplate {
        final DelegationAuthority.Evidence evidence;int lockedReads;boolean missing;
        Stored(DelegationAuthority.Evidence evidence){this.evidence=evidence;}
        @Override public <T>T queryForObject(String sql,RowMapper<T> mapper,Object... args){assertEquals("SELECT parent_id FROM pbac_delegation WHERE id=?",sql);assertArrayEquals(new Object[]{ID.toString()},args);lockedReads++;return null;}
        @Override public int update(String sql,Object... args){throw new AssertionError("Coverage must never persist a proof: "+sql);}
        @Override @SuppressWarnings("unchecked") public <T> List<T> query(String sql,RowMapper<T> mapper,Object... args){
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());assertTrue(sql.contains("FOR UPDATE"));
            assertArrayEquals(new Object[]{ID.toString()},args);lockedReads++;
            if(sql.startsWith("SELECT source_proof"))return missing?List.of():List.of((T)evidence);
            if(sql.startsWith("SELECT subject_id"))return (List<T>)(List<?>)BINDINGS;
            throw new AssertionError(sql);
        }
    }
    private static final class Fixture {
        final MutableClock clock;final Current current;final Stored db;final JdbcDelegationAuthority authority;
        Fixture(Instant now,DelegationAuthority.Evidence evidence)throws Exception {
            clock=new MutableClock(now);current=new Current(clock);db=new Stored(evidence);
            authority=new JdbcDelegationAuthority(new DriverManagerDataSource(),current,clock,ZoneOffset.UTC);
            var field=JdbcDelegationAuthority.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(authority,db);
        }
        void run(boolean facts,List<DelegationAuthority.Binding> bindings){
            if(facts)authority.revalidateAndReadFacts(ID,bindings,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT);
            else authority.revalidate(ID,bindings,"registered-worker",DelegationAuthority.Stage.FINAL_COMMIT);
        }
    }
}
