package com.tiny.platform.infrastructure.auth.user.pbac;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TenantUserPageRowsTest {
    @Test void locksOnlySelectedIdentitiesInStableOrderAndPreservesPresentationOrder(){
        var jdbc=mock(JdbcTemplate.class);var locked=new ArrayList<Long>();
        var rows=List.of(Map.<String,Object>of("id",43L,"membership_status","ACTIVE"),Map.<String,Object>of("id",42L,"membership_status","ACTIVE"));
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{
            String sql=call.getArgument(0);Long id=call.getArgument(1);locked.add(id);
            assertTrue(sql.contains("WHERE u.id=? AND tu.tenant_id=?"));assertFalse(sql.contains("10001"));assertEquals(Long.valueOf(21L),call.<Long>getArgument(2));
            return rows.stream().filter(row->row.get("id").equals(id)).toList();
        });
        TenantUserPageRows.lock(jdbc,21,rows);
        assertEquals(List.of(42L,43L),locked);assertEquals(43L,rows.getFirst().get("id"));
    }
    @Test void deletedOrChangedIdentityMembershipOrProfileDoesNotReturnStalePage(){
        for(String column:List.of("membership_status","nickname","enabled","left_at")){
            var jdbc=mock(JdbcTemplate.class);var row=new HashMap<String,Object>();row.put("id",42L);row.put(column,"before");
            var current=new HashMap<>(row);current.put(column,"after");
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(current));
            assertEquals(409,assertThrows(ResponseStatusException.class,()->TenantUserPageRows.lock(jdbc,21,List.of(row))).getStatusCode().value());
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of());
            assertThrows(ResponseStatusException.class,()->TenantUserPageRows.lock(jdbc,21,List.of(row)));
        }
    }
    @Test void membershipChangedAfterPageSelectionIsObservedByCurrentRead() throws Exception{
        var jdbc=mock(JdbcTemplate.class);var ready=new CountDownLatch(1);var changed=new CountDownLatch(1);
        var row=Map.<String,Object>of("id",42L,"membership_status","ACTIVE");var current=new AtomicReference<>(row);
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{ready.countDown();assertTrue(changed.await(5,TimeUnit.SECONDS));return List.of(current.get());});
        try(var threads=Executors.newSingleThreadExecutor()){
            var mutation=threads.submit(()->{assertTrue(ready.await(5,TimeUnit.SECONDS));current.set(Map.of("id",42L,"membership_status","LEFT"));changed.countDown();return null;});
            assertThrows(ResponseStatusException.class,()->TenantUserPageRows.lock(jdbc,21,List.of(row)));mutation.get(5,TimeUnit.SECONDS);
        }finally{changed.countDown();}
    }
}
