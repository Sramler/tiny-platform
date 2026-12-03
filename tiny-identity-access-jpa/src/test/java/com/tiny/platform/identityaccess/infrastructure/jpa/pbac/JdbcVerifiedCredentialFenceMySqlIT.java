package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.util.UUID;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
/** Actual183 schema, original authenticated evidence, current locking reads and concurrent reset barrier. */
class JdbcVerifiedCredentialFenceMySqlIT extends NativeCredentialMySqlFixture {
    @BeforeEach void prepare()throws Exception{prepareNative();jdbc.execute("CREATE TABLE business_result(id BIGINT PRIMARY KEY)");}
    @AfterEach void cleanup(){cleanupNative();}
    private TransactionTemplate transaction(){var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);return tx;}
    @Test void missingOrWrongOriginalCredentialCannotReachBusiness(){
        assertThrows(VerifiedCredentialContext.Rejected.class,()->transaction().execute(status->{JdbcVerifiedCredentialFence.lock(jdbc,7,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC);jdbc.update("INSERT INTO business_result VALUES(1)");return null;}));
        try(var authenticated=VerifiedCredentialContext.bind(original)){
            assertThrows(VerifiedCredentialContext.Rejected.class,()->transaction().execute(status->{JdbcVerifiedCredentialFence.lock(jdbc,8,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC);return null;}));
            assertThrows(VerifiedCredentialContext.Rejected.class,()->transaction().execute(status->{JdbcVerifiedCredentialFence.lock(jdbc,7,2L,"TENANT",2L,clock,java.time.ZoneOffset.UTC);return null;}));
            transaction().executeWithoutResult(status->{JdbcVerifiedCredentialFence.lock(jdbc,7,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC);jdbc.update("INSERT INTO business_result VALUES(1)");});
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_result",Integer.class));assertNull(VerifiedCredentialContext.current());
    }
    @Test void committedGlobalResetCannotReuseAnOlderRepeatableReadSnapshot(){rejectCommittedReset("GLOBAL");}
    @Test void committedScopedResetCannotReuseAnOlderRepeatableReadSnapshot(){rejectCommittedReset("TENANT");}
    private void rejectCommittedReset(String scope){
        try(var authenticated=VerifiedCredentialContext.bind(original)){
            assertThrows(VerifiedCredentialContext.Rejected.class,()->transaction().executeWithoutResult(status->{
                assertEquals(1L,jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE scope_type=?",Long.class,scope));
                try(var connection=source.getConnection();var statement=connection.prepareStatement("UPDATE user_token_security_state SET token_version=token_version+1,token_not_before='2026-10-08 00:00:00' WHERE scope_type=?")){statement.setString(1,scope);statement.executeUpdate();}catch(java.sql.SQLException failure){throw new IllegalStateException(failure);}
                assertEquals(1L,jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE scope_type=?",Long.class,scope));
                jdbc.update("INSERT INTO business_result VALUES(1)");JdbcVerifiedCredentialFence.lock(jdbc,7,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC);
            }));
        }
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_result",Integer.class));
    }
    @Test void resetWaitsUntilBusinessCommitThenOriginalCredentialIsRevoked() throws Exception {
        try(var authenticated=VerifiedCredentialContext.bind(original);var pool=Executors.newSingleThreadExecutor()){
            var started=new CountDownLatch(1);var pending=new java.util.concurrent.atomic.AtomicReference<Future<?>>();
            transaction().executeWithoutResult(status->{JdbcVerifiedCredentialFence.lock(jdbc,7,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC);
                pending.set(pool.submit(()->{started.countDown();new JdbcTemplate(source).update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE scope_type='GLOBAL'");}));
                try{assertTrue(started.await(2,TimeUnit.SECONDS));assertThrows(TimeoutException.class,()->pending.get().get(150,TimeUnit.MILLISECONDS));}catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IllegalStateException(failure);}
                jdbc.update("INSERT INTO business_result VALUES(1)");
            });pending.get().get(5,TimeUnit.SECONDS);
            assertThrows(VerifiedCredentialContext.Rejected.class,()->transaction().executeWithoutResult(status->JdbcVerifiedCredentialFence.lock(jdbc,7,1L,"TENANT",1L,clock,java.time.ZoneOffset.UTC)));
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_result",Integer.class));
    }
}
