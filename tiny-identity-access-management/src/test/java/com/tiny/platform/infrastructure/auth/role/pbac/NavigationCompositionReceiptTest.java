package com.tiny.platform.infrastructure.auth.role.pbac;
import com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NavigationCompositionReceiptTest {
    @AfterEach void clear(){TransactionSynchronizationManager.clear();}
    @Test void sameCommandCannotChangeBusinessIntent() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? FOR UPDATE",Long.class,9L,null,"PLATFORM")).thenReturn(List.of(9L));
        var store=spy(new JdbcRoleNavigationStore(jdbc));
        var snapshot=new JdbcRoleNavigationStore.Snapshot("2","catalog",List.of(),Set.of());
        doReturn(snapshot).when(store).applyDelta(eq(9L),eq("PLATFORM"),isNull(),eq("1"),eq("catalog"),anySet(),anySet(),eq(7L),any(java.util.function.Consumer.class));
        UUID id=UUID.randomUUID();
        var receipts=new ArrayList<Map<String,Object>>();
        when(jdbc.queryForList("SELECT payload_hash,result_revision FROM role_navigation_receipt WHERE command_id=? FOR UPDATE",id.toString())).thenAnswer(call->List.copyOf(receipts));
        doAnswer(call->{receipts.add(Map.of("payload_hash",call.getArgument(5),"result_revision",2L));return 1;}).when(jdbc).update(startsWith("INSERT INTO role_navigation_receipt"),eq(id.toString()),eq(9L),eq(7L),isNull(),anyString(),eq(2L));
        store.applyDelta(9,"PLATFORM",null,"1","catalog",Set.of(),Set.of(),7,id,"condition-A",ignored->{});
        assertEquals(1,receipts.size());
        assertThrows(ConcurrentModificationException.class,()->store.applyDelta(9,"PLATFORM",null,"1","catalog",Set.of(),Set.of(),7,id,"condition-B",ignored->{}));
        assertThrows(ConcurrentModificationException.class,()->store.applyDelta(9,"PLATFORM",null,"1","catalog",Set.of(),Set.of(),7,id,"",ignored->{}));
    }
}
