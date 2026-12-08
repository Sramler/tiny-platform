package com.tiny.platform.infrastructure.export.pbac;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Receipts describe captured output; stored facts are never treated as current row facts. */
final class JdbcNativeExportManifest {
    static final int DIGEST_READ_ROWS = 4096;

    record Sheet(int number,String dataset,String range,String rangeHash,long rows,boolean complete,long leaseToken){}
    record Entry(int sheet,long position,long rowId,long revision,Instant validUntil,String digest){}
    private final NamedParameterJdbcTemplate jdbc;private final ObjectMapper mapper;private final ZoneId storedZone;private final Clock clock;
    JdbcNativeExportManifest(DataSource source,ObjectMapper mapper,ZoneId storedZone,Clock clock){this.jdbc=new NamedParameterJdbcTemplate(source);this.mapper=mapper;this.storedZone=storedZone;this.clock=clock;}
    void sheet(UUID job,int number,String dataset,String range,String hash){
        transaction();if(number<0 || number>=32 || !Set.of("user","demo_export_usage").contains(dataset) || !hash.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Exact native sheet receipt required");
        one(jdbc.update("INSERT INTO pbac_export_sheet(job_id,sheet_no,dataset,range_document,range_sha256) VALUES(:job,:sheet,:dataset,:range,:hash)",Map.of("job",job.toString(),"sheet",number,"dataset",dataset,"range",range,"hash",hash)));
    }
    void append(UUID job,int sheet,String dataset,long position,List<JdbcNativeExportRows.Row> rows){
        transaction();if(position<0 || rows.size()>NativeExportRowIterator.GENERATION_BATCH_ROWS || rows.stream().anyMatch(row->row.id()<1 || row.revision()<1))throw new IllegalArgumentException("Bounded verified row receipt required");
        // The deployed sheet trigger allows at most 256 positions per cursor update.
        // Both writes stay inside the same row authorization and job transaction.
        if (rows.isEmpty()) {
            appendPositions(job, sheet, dataset, position, rows);
        }
        for (int start = 0; start < rows.size(); start += 256) {
            appendPositions(job, sheet, dataset, Math.addExact(position, start),
                    rows.subList(start, Math.min(start + 256, rows.size())));
        }
    }

    private void appendPositions(UUID job,int sheet,String dataset,long position,List<JdbcNativeExportRows.Row> rows){
        var cursor=jdbc.query("SELECT rows_written,complete FROM pbac_export_sheet WHERE job_id=:job AND sheet_no=:sheet FOR UPDATE",Map.of("job",job.toString(),"sheet",sheet),(rs,n)->new long[]{rs.getLong(1),rs.getBoolean(2)?1:0});
        if(cursor.size()!=1 || cursor.getFirst()[0]!=position || cursor.getFirst()[1]!=0)throw new IllegalStateException("Native manifest cursor changed");
        long next=position;var parameters=new HashMap<String,Object>();parameters.put("job",job.toString());parameters.put("sheet",sheet);var values=new ArrayList<String>();
        for(int n=0;n<rows.size();n++){
            var row=rows.get(n);String prefix="r"+n;values.add("(:job,:sheet,:"+prefix+"position,:"+prefix+"row,:"+prefix+"revision,:"+prefix+"until,:"+prefix+"digest)");
            parameters.put(prefix+"position",next++);parameters.put(prefix+"row",row.id());parameters.put(prefix+"revision",row.revision());parameters.put(prefix+"digest",NativeExportDigest.row(dataset,row));
            parameters.put(prefix+"until",row.validUntil().equals(Instant.MAX)?null:LocalDateTime.ofInstant(row.validUntil(),storedZone));
        }
        if(!rows.isEmpty()&&jdbc.update("INSERT INTO pbac_export_manifest(job_id,sheet_no,position_no,row_id,row_revision,row_valid_until,row_digest) VALUES "+String.join(",",values),parameters)!=rows.size())throw new IllegalStateException("Exact bounded native manifest batch required");
        if(!rows.isEmpty())one(jdbc.update("UPDATE pbac_export_sheet SET rows_written=:written,last_row_id=:last WHERE job_id=:job AND sheet_no=:sheet AND rows_written=:old AND complete=FALSE",Map.of("written",next,"last",rows.getLast().id(),"job",job.toString(),"sheet",sheet,"old",position)));
    }
    void complete(UUID job,int sheet,long expected){
        transaction();one(jdbc.update("UPDATE pbac_export_sheet SET complete=TRUE WHERE job_id=:job AND sheet_no=:sheet AND rows_written=:rows AND complete=FALSE",Map.of("job",job.toString(),"sheet",sheet,"rows",expected)));
    }
    List<Entry> batch(UUID job,int sheet,long after,int count){
        if(count>64)throw new IllegalArgumentException("Bounded row manifest read required");return digestBatch(job,sheet,after,count);
    }
    List<Entry> digestBatch(UUID job,int sheet,long after,int count){
        transaction();if(after< -1 || count<1 || count>DIGEST_READ_ROWS)throw new IllegalArgumentException("Bounded ordered manifest read required");
        var entries=List.copyOf(jdbc.query("SELECT position_no,row_id,row_revision,row_valid_until,row_digest FROM pbac_export_manifest WHERE job_id=:job AND sheet_no=:sheet AND position_no>:after ORDER BY position_no LIMIT :count FOR SHARE",Map.of("job",job.toString(),"sheet",sheet,"after",after,"count",count),
            (rs,n)->new Entry(sheet,rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getObject(4,LocalDateTime.class)==null?Instant.MAX:rs.getObject(4,LocalDateTime.class).atZone(storedZone).toInstant(),rs.getString(5))));
        if(entries.stream().anyMatch(entry->!clock.instant().isBefore(entry.validUntil())))throw new IllegalStateException("Native manifest time boundary reached");return entries;
    }
    List<Sheet> sheets(UUID job){
        transaction();return List.copyOf(jdbc.query("SELECT sheet_no,dataset,range_document,range_sha256,rows_written,complete,lease_token FROM pbac_export_sheet WHERE job_id=:job ORDER BY sheet_no FOR SHARE",Map.of("job",job.toString()),(rs,n)->new Sheet(rs.getInt(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getLong(5),rs.getBoolean(6),rs.getLong(7))));
    }
    void requireComplete(UUID job,int sheets){
        transaction();var rows=jdbc.query("SELECT sheet_no,rows_written,complete,lease_token FROM pbac_export_sheet WHERE job_id=:job ORDER BY sheet_no FOR SHARE",Map.of("job",job.toString()),(rs,n)->new long[]{rs.getInt(1),rs.getLong(2),rs.getBoolean(3)?1:0});
        if(rows.size()!=sheets)throw new IllegalStateException("Native sheet receipt count differs");
        for(int n=0;n<rows.size();n++){var row=rows.get(n);if(row[0]!=n || row[1]<0 || row[2]!=1)throw new IllegalStateException("Native sheet receipt incomplete");Long actual=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=:job AND sheet_no=:sheet",Map.of("job",job.toString(),"sheet",n),Long.class);if(actual==null || actual!=row[1])throw new IllegalStateException("Native row receipt count differs");}
    }
    private static void one(int count){if(count!=1)throw new IllegalStateException("Native manifest CAS lost");}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Owned repeatable-read manifest transaction required");}
}
