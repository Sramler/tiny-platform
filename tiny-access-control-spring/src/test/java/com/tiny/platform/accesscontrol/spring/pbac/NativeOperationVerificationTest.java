package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationVerificationStore;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialRealmProofFence;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.security.access.AccessDeniedException;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class NativeOperationVerificationTest {
    final Instant now=Instant.parse("2026-10-24T04:00:00Z");
    final PolicyModel.Scope scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    final String action="access:permission:read";
    CredentialRealmProof proof(String factor,Instant at){return new CredentialRealmProof(1481,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),factor,at,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));}
    VerifiedCredentialContext.Snapshot original(){return new VerifiedCredentialContext.Snapshot(1481,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(1800),now.plusSeconds(1800),List.of(proof("FACTOR_PASSWORD",now.minusSeconds(600))),VerifiedCredentialContext.Kind.REQUEST);}
    PolicyModel.Request request(){return new PolicyModel.Request("1481",scope,scope,action,"permission",true,Map.of(),now);}
    NativeOperationVerification service(OperationVerification.Requirement requirement)throws Exception {
        var service=new NativeOperationVerification(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),mock(CredentialRealmVerifier.class),mock(CredentialTotpVerifier.class),mock(OriginalCredentialTransactionFence.class),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);
        var store=mock(JdbcOperationVerificationStore.class);when(store.read(scope,action)).thenReturn(requirement);
        var field=NativeOperationVerification.class.getDeclaredField("store");field.setAccessible(true);field.set(service,store);return service;
    }
    OperationVerification.Requirement required(){return new OperationVerification.Requirement(action,"2",true,Set.of(OperationVerification.Method.PASSWORD),60);}
    @Test void absentConfigurationDoesNotInventVerificationOrGrant()throws Exception{var service=service(OperationVerification.Requirement.absent(action));assertEquals(now.plusSeconds(100),service.check(request(),now.plusSeconds(100)));}
    @Test void recentLoginIsNotIndependentStepUp()throws Exception{var service=service(required());try(var context=VerifiedCredentialContext.bind(original())){assertThrows(OperationVerification.Required.class,()->service.check(request(),now.plusSeconds(100)));}}
    @Test void changedRevisionWrongMethodExpiredAndDifferentOriginalAreRejected()throws Exception{
        var service=service(required());var original=original();
        var receipts=List.of(
            new NativeOperationVerification.Receipt(action,"1",original,proof("FACTOR_PASSWORD",now)),
            new NativeOperationVerification.Receipt(action,"2",original,proof("FACTOR_TOTP",now)),
            new NativeOperationVerification.Receipt(action,"2",original,proof("FACTOR_PASSWORD",now.minusSeconds(60))),
            new NativeOperationVerification.Receipt(action,"2",original,proof("FACTOR_PASSWORD",now.plusSeconds(1))),
            new NativeOperationVerification.Receipt("access:permission:grant","2",original,proof("FACTOR_PASSWORD",now)));
        try(var context=VerifiedCredentialContext.bind(original)){
            for(var receipt:receipts)try(var evidence=OperationVerification.bind(key->receipt)){assertThrows(OperationVerification.Required.class,()->service.check(request(),now.plusSeconds(100)));}
        }
    }
    @Test void validReceiptRechecksMaterialAndTightensDeadlineWithoutChangingLogin()throws Exception{
        var service=service(required());var original=original();var factor=proof("FACTOR_PASSWORD",now.minusSeconds(10));var receipt=new NativeOperationVerification.Receipt(action,"2",original,factor);
        try(var material=mockStatic(JdbcCredentialRealmProofFence.class);var context=VerifiedCredentialContext.bind(original);var evidence=OperationVerification.bind(key->receipt)){
            material.when(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(50)))).thenReturn(now.plusSeconds(50));
            assertEquals(now.plusSeconds(50),service.check(request(),now.plusSeconds(100)));
            assertEquals(now.minusSeconds(600),VerifiedCredentialContext.current().originalFactors().getFirst().verifiedAt());
            material.verify(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(50))));
        }
    }
    @Test void configuredReceiptProtectsCommitEvenWhenCallerDiscardsReturnedDeadline()throws Exception{
        var service=service(required());var original=original();var factor=proof("FACTOR_PASSWORD",now.minusSeconds(10));
        var receipt=new NativeOperationVerification.Receipt(action,"2",original,factor);
        var current=new java.util.concurrent.atomic.AtomicReference<>(now);
        Clock advancing=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return current.get();}};
        var commitFence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(mock(DataSource.class),advancing,ZoneOffset.UTC);
        var field=NativeOperationVerification.class.getDeclaredField("originalFence");field.setAccessible(true);
        var originalFence=(OriginalCredentialTransactionFence)field.get(service);
        doAnswer(call->{commitFence.guardUntil(call.getArgument(0),call.getArgument(1));return null;}).when(originalFence).guardUntil(any(),any());
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try(var material=mockStatic(JdbcCredentialRealmProofFence.class);var context=VerifiedCredentialContext.bind(original);var evidence=OperationVerification.bind(key->receipt)){
            material.when(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),any())).thenReturn(now.plusSeconds(50));
            service.check(request(),now.plusSeconds(100));
            var checks=org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertFalse(checks.isEmpty());checks.forEach(check->check.beforeCommit(false));
            current.set(now.plusSeconds(50));
            assertThrows(VerifiedCredentialContext.Rejected.class,()->checks.forEach(check->check.beforeCommit(false)));
        }finally{
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
    @Test void slidingIdleDeadlineDoesNotChangeIdentityOrExtendCapturedReceipt()throws Exception{
        var service=service(required());var original=original();
        var captured=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),now.plusSeconds(20),original.originalFactors(),original.kind());
        var factor=proof("FACTOR_PASSWORD",now);var receipt=new NativeOperationVerification.Receipt(action,"2",captured,factor);
        try(var material=mockStatic(JdbcCredentialRealmProofFence.class);var context=VerifiedCredentialContext.bind(original);var evidence=OperationVerification.bind(key->receipt)){
            material.when(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(20)))).thenReturn(now.plusSeconds(20));
            assertEquals(now.plusSeconds(20),service.check(request(),now.plusSeconds(100)));
        }
        var changed=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),"b".repeat(64),original.tokenNotBefore(),original.authenticationUntil(),original.authorityUntil(),original.originalFactors(),original.kind());
        try(var context=VerifiedCredentialContext.bind(changed);var evidence=OperationVerification.bind(key->receipt)){assertThrows(OperationVerification.Required.class,()->service.check(request(),now.plusSeconds(100)));}
    }
    @Test void consumedNonceCannotInvokeCredentialVerifierAgain()throws Exception{
        var service=service(required());var original=original();var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var field=NativeOperationVerification.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(service,jdbc);
        var challenge=new NativeOperationVerification.Challenge("12345678-1234-1234-1234-123456789abc",action,"2",Set.of(OperationVerification.Method.PASSWORD),60,now.plusSeconds(120),"");
        try(var context=VerifiedCredentialContext.bind(original)){
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.verify(new NativeOperationVerification.Pending(challenge,original),challenge.nonce(),OperationVerification.Method.PASSWORD,"never-log-this"));
        }
    }
    @Test void verifierReturnsIndependentReceiptWithoutReplacingOriginalLoginProof()throws Exception{
        var service=service(required());var original=original();var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        var field=NativeOperationVerification.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(service,jdbc);
        var verifier=mock(CredentialRealmVerifier.class);var factor=proof("FACTOR_PASSWORD",now);when(verifier.verifyPassword(eq(1481L),any(),eq("never-log-this"))).thenReturn(factor);
        field=NativeOperationVerification.class.getDeclaredField("password");field.setAccessible(true);field.set(service,(java.util.function.Supplier<CredentialRealmVerifier>)()->verifier);
        var challenge=new NativeOperationVerification.Challenge("12345678-1234-1234-1234-123456789abc",action,"2",Set.of(OperationVerification.Method.PASSWORD),60,now.plusSeconds(120),"");
        var current=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),now.plusSeconds(1799),original.originalFactors(),original.kind());
        try(var context=VerifiedCredentialContext.bind(current);var material=mockStatic(JdbcCredentialRealmProofFence.class)){
            material.when(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),any())).thenReturn(now.plusSeconds(60));
            var receipt=service.verify(new NativeOperationVerification.Pending(challenge,original),challenge.nonce(),OperationVerification.Method.PASSWORD,"never-log-this");
            assertEquals(factor,receipt.proof());assertEquals(current,VerifiedCredentialContext.current());assertEquals("2",receipt.revision());
            verify(verifier,times(1)).verifyPassword(eq(1481L),any(),eq("never-log-this"));
        }
    }
    @Test void nonInteractiveHostsDoNotNeedPasswordAdaptersButStillEnforceTheGate()throws Exception{
        var host=new NativeOperationVerification(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),()->null,()->null,mock(OriginalCredentialTransactionFence.class),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);
        var store=mock(JdbcOperationVerificationStore.class);when(store.read(scope,action)).thenReturn(required());var field=NativeOperationVerification.class.getDeclaredField("store");field.setAccessible(true);field.set(host,store);
        assertThrows(OperationVerification.Required.class,()->host.check(request(),now.plusSeconds(100)));
    }
    @Test void noBoundEvidenceSurvivesCleanupAndInvalidConfigurationFailsClosed(){
        assertThrows(IllegalArgumentException.class,()->new OperationVerification.Requirement(action,"1",true,Set.of(),300));
        assertThrows(IllegalArgumentException.class,()->new OperationVerification.Requirement(action,"1",true,Set.of(OperationVerification.Method.TOTP),1801));
        assertThrows(IllegalArgumentException.class,()->new OperationVerification.Requirement(action,"01",false,Set.of(),0));
        assertThrows(IllegalArgumentException.class,()->new OperationVerification.Requirement(action,"1",false,Set.of(OperationVerification.Method.PASSWORD),0));
        assertNull(OperationVerification.evidence("x"));
    }
    VerifiedCredentialContext.Snapshot delegated(){var o=original();return new VerifiedCredentialContext.Snapshot(o.subjectId(),o.tenantId(),o.scopeType(),o.scopeId(),o.tokenSecurityVersion(),o.tokenNotBefore(),o.authenticationUntil(),now.plusSeconds(40),o.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION);}
    @Test void disabledDelegatedConfigurationDoesNotRequireOrInventReceipt()throws Exception {
        var service=service(OperationVerification.Requirement.absent(action));
        try(var context=VerifiedCredentialContext.bind(delegated())){assertEquals(now.plusSeconds(30),service.checkDelegated(request(),now.plusSeconds(30),null));}
    }
    @Test void persistedReceiptRequiresCurrentRevisionMethodOriginalAndFreshProof()throws Exception {
        var service=service(required());
        try(var context=VerifiedCredentialContext.bind(delegated())){
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.checkDelegated(request(),now.plusSeconds(100),null));
            for(var receipt:List.of(new NativeOperationVerification.Receipt(action,"1",original(),proof("FACTOR_PASSWORD",now)),new NativeOperationVerification.Receipt(action,"2",original(),proof("FACTOR_TOTP",now)),new NativeOperationVerification.Receipt(action,"2",original(),proof("FACTOR_PASSWORD",now.minusSeconds(60)))))
                assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.checkDelegated(request(),now.plusSeconds(100),receipt));
        }
    }
    @Test void reusingLockedBatchConfigurationStillVerifiesEachReceipt() throws Exception {
        var ds = mock(DataSource.class);
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.getDataSource()).thenReturn(ds);
        when(jdbc.query(endsWith("FOR SHARE"), org.mockito.ArgumentMatchers.<RowMapper<OperationVerification.Requirement>>any(),
                eq(0L), eq(action))).thenReturn(List.of(required()));
        var service = service(required());
        var store = NativeOperationVerification.class.getDeclaredField("store");
        store.setAccessible(true);
        store.set(service,new JdbcOperationVerificationStore(jdbc));
        var factor = proof("FACTOR_PASSWORD",now.minusSeconds(30));
        var receipt = new NativeOperationVerification.Receipt(action,"2",original(),factor);
        var stale = new NativeOperationVerification.Receipt(action,"2",original(),proof("FACTOR_PASSWORD",now.minusSeconds(61)));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        TransactionSynchronizationManager.bindResource(ds,new ConnectionHolder(mock(Connection.class)));
        try (var material = mockStatic(JdbcCredentialRealmProofFence.class); var context = VerifiedCredentialContext.bind(delegated())) {
            material.when(() -> JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(30))))
                    .thenReturn(now.plusSeconds(30));
            JdbcOperationVerificationStore.reuseLockedReads(ds,() -> {
                assertEquals(now.plusSeconds(30),service.checkDelegated(request(),now.plusSeconds(100),receipt));
                assertThrows(AccessDeniedException.class,
                        () -> service.checkDelegated(request(),now.plusSeconds(100),null));
                assertThrows(AccessDeniedException.class,
                        () -> service.checkDelegated(request(),now.plusSeconds(100),stale));
                assertEquals(now.plusSeconds(30),service.checkDelegated(request(),now.plusSeconds(100),receipt));
                return null;
            });
            material.verify(() -> JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(30))),times(2));
            verify(jdbc).query(endsWith("FOR SHARE"), any(RowMapper.class),eq(0L),eq(action));
        } finally {
            TransactionSynchronizationManager.unbindResource(ds);
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void persistedPasswordReceiptCapsWorkerAtBothOriginalLeaseAndFactorTime()throws Exception {
        var service=service(required());var factor=proof("FACTOR_PASSWORD",now.minusSeconds(30));var receipt=new NativeOperationVerification.Receipt(action,"2",original(),factor);
        try(var material=mockStatic(JdbcCredentialRealmProofFence.class);var context=VerifiedCredentialContext.bind(delegated())){
            material.when(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(30)))).thenReturn(now.plusSeconds(30));
            assertEquals(now.plusSeconds(30),service.checkDelegated(request(),now.plusSeconds(100),receipt));
            assertEquals(VerifiedCredentialContext.Kind.DELEGATION,VerifiedCredentialContext.current().kind());
            material.verify(()->JdbcCredentialRealmProofFence.lock(any(),eq(1481L),any(),eq(List.of(factor)),any(),any(),eq(now.plusSeconds(30))));
        }
    }
}
