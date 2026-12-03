package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** No database writes: exercise revocation, material expiry and commit-time expiry together. */
class JdbcVerifiedCredentialFenceTest {
    private static final Instant NOW=Instant.parse("2026-10-25T00:00:00Z");
    private static final LocalDateTime EPOCH=LocalDateTime.ofInstant(Instant.EPOCH,ZoneOffset.UTC);
    @Test void returnsMaterialDeadlineAndStillRejectsExpiryBeforeCommit() throws Exception {
        var jdbc=new Rows();var clock=new MutableClock();
        inTransaction(()->{
            assertEquals(NOW.plusSeconds(90),JdbcVerifiedCredentialFence.lock(jdbc,7,null,"PLATFORM",null,clock,ZoneOffset.UTC));
            assertEquals(1, jdbc.strongReads);
            assertEquals(1,jdbc.materialReads);
            clock.now=NOW.plusSeconds(90);
            for(var synchronization:TransactionSynchronizationManager.getSynchronizations())
                assertThrows(VerifiedCredentialContext.Rejected.class,()->synchronization.beforeCommit(false));
        });
    }
    @Test void revokedStrongStateRejectsBeforeReadingMaterial() throws Exception {
        var jdbc=new Rows();jdbc.version=2;
        inTransaction(()->{
            assertThrows(VerifiedCredentialContext.Rejected.class,()->JdbcVerifiedCredentialFence.lock(jdbc,7,null,"PLATFORM",null,new MutableClock(),ZoneOffset.UTC));
            assertEquals(0,jdbc.materialReads);
        });
    }
    @Test void changedMaterialGenerationRejects() throws Exception {
        var jdbc=new Rows();jdbc.generation=2;
        inTransaction(()->assertThrows(VerifiedCredentialContext.Rejected.class,()->JdbcVerifiedCredentialFence.lock(jdbc,7,null,"PLATFORM",null,new MutableClock(),ZoneOffset.UTC)));
    }
    @Test void matchingFactorOriginStillRequiresAnUnchangedAdmittedVersion() throws Exception {
        var jdbc = new Rows();
        inTransaction(() -> {
            var original = VerifiedCredentialContext.current();
            var stale = new VerifiedCredentialContext.Snapshot(7, null, "PLATFORM", null, "f".repeat(64),
                original.tokenNotBefore(), original.authenticationUntil(), original.authorityUntil(),
                original.originalFactors(), original.kind());
            try (var ignored = VerifiedCredentialContext.bind(stale)) {
                assertThrows(VerifiedCredentialContext.Rejected.class,
                    () -> JdbcVerifiedCredentialFence.lock(jdbc, 7, null, "PLATFORM", null, new MutableClock(), ZoneOffset.UTC));
            }
            assertEquals(1, jdbc.strongReads);
            assertEquals(0, jdbc.materialReads);
        });
    }
    @Test void targetResetChallengesPasswordButGlobalResetRejectsSource() throws Exception {
        var jdbc = new Rows();
        var target = new ActiveScopeCredentialAcceptance.Target("TENANT", 2L, 2L);
        inTransaction(() -> {
            var source = VerifiedCredentialContext.current();
            jdbc.tenantCutoff = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
            assertThrows(ActiveScopeCredentialAcceptance.TargetReauthenticationRequired.class, () ->
                JdbcCredentialRealmProofFence.lockTargetAdmission(jdbc, 7, target, source.originalFactors(), new MutableClock(), ZoneOffset.UTC, source.authorityUntil()));
            jdbc.version++;
            assertThrows(VerifiedCredentialContext.Rejected.class, () ->
                JdbcCredentialRealmProofFence.lockTargetAdmission(jdbc, 7, target, source.originalFactors(), new MutableClock(), ZoneOffset.UTC, source.authorityUntil()));
        });
    }
    @Test void targetOnlyExpiryDeniesSwitchAndOriginalExpiryKeepsPrecedence() {
        var later = NOW.plusSeconds(1);
        assertThrows(ActiveScopeCredentialAcceptance.TargetUnavailable.class, () ->
            JdbcActiveScopeCredentialAcceptance.checkDeadlines(later, NOW, NOW));
        assertThrows(VerifiedCredentialContext.Rejected.class, () ->
            JdbcActiveScopeCredentialAcceptance.checkDeadlines(NOW, NOW, NOW));
    }
    @Test void requiresOwningTransaction() {
        assertThrows(IllegalStateException.class,()->JdbcVerifiedCredentialFence.lock(new Rows(),7,null,"PLATFORM",null,new MutableClock(),ZoneOffset.UTC));
    }
    @Test void inactiveOrMissingAccountIsRejectedBySharedAccountCheck() throws Exception {
        var jdbc=new Rows();
        inTransaction(()->{
            JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc,7);
            jdbc.active=false;
            assertThrows(VerifiedCredentialContext.Rejected.class,()->JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc,7));
        });
    }
    @Test void originalProofRecheckUsesSharedIdentityLockButStillRejectsInactiveIdentity() throws Exception {
        var jdbc=new Rows();jdbc.exclusive=false;
        inTransaction(()->{
            JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc,7,false);
            jdbc.active=false;
            assertThrows(VerifiedCredentialContext.Rejected.class,()->JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc,7,false));
        });
    }
    private void inTransaction(Runnable action) throws Exception {
        var state=TokenSecurityStates.effective(7,null,"PLATFORM",null,1,1,EPOCH,EPOCH);
        var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH);
        var factor=new CredentialRealmProof(7,17,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",NOW.minusSeconds(1),origin);
        var snapshot=new VerifiedCredentialContext.Snapshot(7,null,"PLATFORM",null,state.tokenSecurityVersion(),Instant.EPOCH,NOW.plusSeconds(300),NOW.plusSeconds(300),List.of(factor),VerifiedCredentialContext.Kind.REQUEST);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try(var ignored=VerifiedCredentialContext.bind(snapshot)){action.run();}
        finally{TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);}
    }
    private static class MutableClock extends Clock {
        Instant now=NOW;
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
    }
    private static class Rows extends JdbcTemplate {
        long version=1,generation=1;int materialReads,strongReads;boolean active=true,exclusive=true;
        LocalDateTime tenantCutoff = EPOCH;
        @Override public <T> List<T> queryForList(String sql,Class<T> type,Object... args) {
            assertTrue(sql.contains("FROM `user`"));
            assertTrue(sql.endsWith(exclusive?"FOR UPDATE":"FOR SHARE"));
            return active?List.of(type.cast(7L)):List.of();
        }
        @Override public <T> List<T> query(String sql,RowMapper<T> mapper,Object... args) {
            List<Object[]> rows;
            if(sql.contains("FROM user_token_security_state")){
                strongReads++;
                assertTrue(sql.endsWith("FOR SHARE"));
                rows=List.of(new Object[]{"GLOBAL",version,EPOCH},new Object[]{args[1],1L,"TENANT".equals(args[1])?tenantCutoff:EPOCH});
            }
            else if(sql.contains("FROM user_auth_credential")){
                materialReads++;
                rows=Collections.singletonList(new Object[]{7L,generation,"GLOBAL","LOCAL","PASSWORD",LocalDateTime.ofInstant(NOW.plusSeconds(90),ZoneOffset.UTC),null});
            }else throw new AssertionError("Unexpected query: "+sql);
            var result=new ArrayList<T>();
            try{for(var values:rows){
                var rs=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,arguments)->{
                    if(Set.of("getString","getLong","getObject").contains(method.getName()))return values[(Integer)arguments[0]-1];
                    throw new UnsupportedOperationException(method.getName());
                });
                result.add(mapper.mapRow(rs,result.size()));
            }}catch(java.sql.SQLException e){throw new AssertionError(e);}
            return result;
        }
    }
}
