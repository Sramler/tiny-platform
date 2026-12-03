package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequirementsRevisionStoreTest {
    @AfterEach void clearTransaction() { TransactionSynchronizationManager.setActualTransactionActive(false); }
    @Test void requiresOwnerTransactionAndRejectsMissingOrNoncanonicalRevisions() {
        var jdbc=mock(JdbcTemplate.class);var store=new RequirementsRevisionStore(jdbc);
        assertThrows(IllegalStateException.class,()->store.compareAndAdvance(RequirementsRevisionStore.Owner.MENU,1,null,"0"));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        for(String invalid: new String[]{null,"","01","-1","1.0","1000000000000000000"})
            assertThrows(IllegalArgumentException.class,()->store.compareAndAdvance(RequirementsRevisionStore.Owner.MENU,1,null,invalid));
        verifyNoInteractions(jdbc);
    }
    @Test void atomicCasDoesNotAcceptOldVersionEvenWhenContentReturnsToOriginal() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var jdbc=mock(JdbcTemplate.class);var store=new RequirementsRevisionStore(jdbc);
        String sql="UPDATE menu SET requirements_revision=requirements_revision+1 WHERE id=? AND tenant_id <=> ? AND requirements_revision=? AND requirements_revision<999999999999999999";
        // Two writes, including returning to the old content, still consume two distinct revisions.
        when(jdbc.update(sql,7L,null,0L)).thenReturn(1,0);
        when(jdbc.update(sql,7L,null,1L)).thenReturn(1);
        store.compareAndAdvance(RequirementsRevisionStore.Owner.MENU,7,null,"0");
        store.compareAndAdvance(RequirementsRevisionStore.Owner.MENU,7,null,"1");
        var conflict=assertThrows(ResponseStatusException.class,()->store.compareAndAdvance(RequirementsRevisionStore.Owner.MENU,7,null,"0"));
        assertEquals(409,conflict.getStatusCode().value());
        verify(jdbc,times(2)).update(sql,7L,null,0L);
    }
    @Test void readLocksExactCarrierAndOwnerNamespace() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var jdbc=mock(JdbcTemplate.class);var store=new RequirementsRevisionStore(jdbc);
        when(jdbc.queryForList("SELECT requirements_revision FROM api_endpoint WHERE id=? AND tenant_id <=> ? FOR UPDATE",Long.class,9L,12L)).thenReturn(List.of(4L));
        assertEquals("4",store.readRevision(RequirementsRevisionStore.Owner.API_ENDPOINT,9,12L));
        verify(jdbc).queryForList("SELECT requirements_revision FROM api_endpoint WHERE id=? AND tenant_id <=> ? FOR UPDATE",Long.class,9L,12L);
        verifyNoMoreInteractions(jdbc);
    }
}
