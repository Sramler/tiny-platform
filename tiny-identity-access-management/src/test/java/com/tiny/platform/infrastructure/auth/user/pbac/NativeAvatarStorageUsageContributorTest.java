package com.tiny.platform.infrastructure.auth.user.pbac;

import java.math.BigDecimal;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NativeAvatarStorageUsageContributorTest {
    @Test void largeRetainedPopulationUsesCurrentByteAggregateAfterItsTenantAnchor(){
        var f=new Fixture();when(f.jdbc.queryForMap(anyString(),any(Object[].class))).thenReturn(Map.of("total_bytes",new BigDecimal("20005000000"),"invalid_sizes",BigDecimal.ZERO));
        assertEquals(20_005_000_000L,f.run());
        var order=inOrder(f.jdbc);order.verify(f.jdbc).queryForList(eq("SELECT id FROM tenant WHERE id=? FOR UPDATE"),eq(Long.class),eq(21L));
        order.verify(f.jdbc).queryForMap(argThat(sql->sql.contains("SUM(OCTET_LENGTH(content_bytes))")&&sql.contains("invalid_sizes")&&sql.endsWith("FOR SHARE")&&!sql.contains("LIMIT")),eq(21L));
    }
    @Test void invalidIndividualImageAndAggregateOverflowRemainRejected(){
        var f=new Fixture();
        for(var row:List.of(Map.<String,Object>of("total_bytes",100L,"invalid_sizes",1L),Map.<String,Object>of("total_bytes",new BigDecimal("9223372036854775808"),"invalid_sizes",0L),Map.<String,Object>of("total_bytes",new BigDecimal("1.5"),"invalid_sizes",0L))){
            when(f.jdbc.queryForMap(anyString(),any(Object[].class))).thenReturn(row);assertThrows(IllegalStateException.class,f::run);
        }
    }
    @Test void missingTenantAnchorAndMissingOwningSnapshotFailBeforeAggregate(){
        var f=new Fixture();assertThrows(IllegalStateException.class,()->f.service.retainedBytes(21));
        when(f.jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenReturn(List.of());
        assertThrows(IllegalStateException.class,f::run);verify(f.jdbc,never()).queryForMap(anyString(),any(Object[].class));
    }
    static final class Fixture{
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final NativeAvatarStorageUsageContributor service=new NativeAvatarStorageUsageContributor(mock(DataSource.class));final TransactionTemplate tx;
        Fixture(){ReflectionTestUtils.setField(service,"jdbc",jdbc);when(jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenReturn(List.of(21L));tx=new TransactionTemplate(new AbstractPlatformTransactionManager(){protected Object doGetTransaction(){return new Object();}protected void doBegin(Object t,TransactionDefinition d){}protected void doCommit(DefaultTransactionStatus s){}protected void doRollback(DefaultTransactionStatus s){}});tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);}
        long run(){return tx.execute(status->service.retainedBytes(21));}
    }
}
