package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class JdbcOperationVerificationStoreTest {
    final PolicyModel.Scope scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    @Test void mutationRequiresOwnedWritableTransaction(){var store=new JdbcOperationVerificationStore(mock(JdbcTemplate.class));assertThrows(IllegalStateException.class,()->store.change(scope,OperationVerification.Requirement.absent("access:permission:read"),1));}
    @Test void compareAndSwapConflictRollsBackRatherThanOverwritingCurrentConfiguration()throws Exception{
        var jdbc=mock(JdbcTemplate.class);when(jdbc.update(anyString(),any(Object[].class))).thenReturn(0);
        var store=new JdbcOperationVerificationStore(jdbc);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {assertThrows(ConcurrentModificationException.class,()->store.change(scope,new OperationVerification.Requirement("access:permission:read","3",true,Set.of(OperationVerification.Method.TOTP),300),1481));}
        finally{TransactionSynchronizationManager.clear();}
    }
    @Test void unconfiguredOperationDoesNotInventMethodsOrAnExpiry(){
        var jdbc=mock(JdbcTemplate.class);
        doReturn(List.of()).when(jdbc).query(startsWith("SELECT revision"),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class));
        var result=new JdbcOperationVerificationStore(jdbc).read(new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"999999"),"system:user:provision");
        assertFalse(result.required());assertEquals(Set.of(),result.methods());assertEquals(0,result.maxAgeSeconds());assertEquals("0",result.revision());
        verify(jdbc,times(1)).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class));
    }
    @Test void explicitDisabledConfigurationRemainsDisabled(){
        var jdbc=mock(JdbcTemplate.class);var override=new OperationVerification.Requirement("platform:policy:propose","2",false,Set.of(),0);
        doReturn(List.of(override)).when(jdbc).query(startsWith("SELECT revision"),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class));
        assertEquals(override,new JdbcOperationVerificationStore(jdbc).read(scope,override.action()));
        verify(jdbc,never()).query(startsWith("SELECT accepted_methods"),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class));
    }
    @Test void scopeOwnerNamespacesRemainSeparate(){assertEquals(0,JdbcOperationVerificationStore.owner(scope));assertEquals(17,JdbcOperationVerificationStore.owner(new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"17")));}
}
