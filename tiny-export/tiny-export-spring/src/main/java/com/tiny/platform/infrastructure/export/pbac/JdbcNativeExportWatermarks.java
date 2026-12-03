package com.tiny.platform.infrastructure.export.pbac;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Data->row-generation->watermark lock order. Changed fast checkpoints end their transaction before full row verification. */
final class JdbcNativeExportWatermarks {
    record Key(String dataset,String scopeKey)implements Comparable<Key>{
        Key {if(!List.of("user","demo_export_usage").contains(dataset)||scopeKey==null||!scopeKey.matches("PLATFORM|TENANT:[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Exact native export watermark scope required");}
        public int compareTo(Key other){int datasetOrder=dataset.compareTo(other.dataset);return datasetOrder==0?scopeKey.compareTo(other.scopeKey):datasetOrder;}
    }
    static final class Changed extends IllegalStateException {Changed(){super("Native export dataset changed; end checkpoint transaction before current row verification");}}
    private final JdbcTemplate jdbc;
    JdbcNativeExportWatermarks(DataSource source){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(10);}
    /** An unlocked starting observation. It grants nothing and must never authorize output. */
    Map<Key,Long> observe(List<Key> keys){require();return read(keys,false);}
    /** Called only AFTER every actual row/current fact/row epoch has been locked and evaluated in this transaction. */
    Map<Key,Long> sealAfterRows(Map<Key,Long> initial){require();Map<Key,Long> current=read(List.copyOf(initial.keySet()),true);if(!current.equals(initial))throw new Changed();return current;}
    /** Fast current generation check only. On mismatch caller MUST roll back, then rerun full verification in a fresh transaction. */
    void checkFast(Map<Key,Long> serverVerified){require();if(!read(List.copyOf(serverVerified.keySet()),true).equals(serverVerified))throw new Changed();}
    private Map<Key,Long> read(List<Key> keys,boolean locked){
        if(keys.isEmpty()||keys.size()>64||keys.stream().distinct().count()!=keys.size())throw new IllegalArgumentException("Bounded distinct dataset scopes required");
        var result=new TreeMap<Key,Long>();
        for(Key key:keys.stream().sorted().toList()){
            List<Long> rows=jdbc.query("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset=? AND scope_key=?"+(locked?" FOR SHARE":""),(rs,n)->rs.getLong(1),key.dataset(),key.scopeKey());
            if(rows.size()!=1||rows.getFirst()<1)throw new IllegalStateException("Native export watermark missing");
            result.put(key,rows.getFirst());
        }
        return Map.copyOf(result);
    }
    private static void require(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))throw new IllegalStateException("Native export watermark requires owning explicit repeatable-read transaction");}
}
