package com.tiny.platform.infrastructure.export.pbac;

import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Durable CAS kernel; callers must hold native original-source/credential/policy fences. */
final class JdbcNativeExportJobs {
    record Job(UUID id,UUID commandId,long subjectId,String scopeType,Long scopeId,String request,String requestHash,
        String execution,String inputHash,UUID delegationId,String status,UUID leaseOwner,long leaseToken,Instant leaseUntil,
        Instant authorityUntil,UUID artifactId,String fileSha256,Long fileSize,String manifestSha256,long rowCount,Instant expiresAt){}
    private final NamedParameterJdbcTemplate jdbc;private final ZoneId storedZone;private final Clock clock;
    JdbcNativeExportJobs(DataSource source,ZoneId storedZone,Clock clock){this.jdbc=new NamedParameterJdbcTemplate(source);this.storedZone=storedZone;this.clock=clock;}
    Optional<Job> lock(UUID id){transaction();return jdbc.query("SELECT * FROM pbac_export_job WHERE id=:id FOR UPDATE",Map.of("id",id.toString()),(rs,n)->map(rs)).stream().findFirst();}
    /** Caller scope is only a lock-order hint. The subsequently locked actual job must match it. */
    Optional<Job> lockAfterTenant(UUID id,String expectedType,Long expectedScope){
        transaction();
        if("TENANT".equals(expectedType)){
            if(expectedScope==null||expectedScope<1||jdbc.query("SELECT id FROM tenant WHERE id=:id FOR UPDATE",Map.of("id",expectedScope),(rs,n)->rs.getLong(1)).size()!=1)throw new IllegalStateException("Exact export tenant missing");
        }else if(!"PLATFORM".equals(expectedType)||expectedScope!=null)throw new IllegalStateException("Invalid export scope");
        var locked=lock(id);if(locked.isEmpty()||!expectedType.equals(locked.get().scopeType())||!Objects.equals(expectedScope,locked.get().scopeId()))throw new IllegalStateException("Export scope differs from persistent lease");
        return locked;
    }
    Optional<Job> byCommand(UUID command){transaction();return jdbc.query("SELECT * FROM pbac_export_job WHERE command_id=:id FOR UPDATE",Map.of("id",command.toString()),(rs,n)->map(rs)).stream().findFirst();}
    void insert(Job job,long reservation,String originTraceparent,boolean synchronous){
        transaction();if(reservation<1||reservation>2_147_483_648L)throw new IllegalArgumentException("Bounded total job storage reservation required");
        if(!job.status().equals("PREPARING") || job.delegationId()!=null || job.leaseOwner()!=null || job.leaseToken()!=0 || job.subjectId()<1
            || !(job.scopeType().equals("PLATFORM")&&job.scopeId()==null || job.scopeType().equals("TENANT")&&job.scopeId()!=null&&job.scopeId()>0)
            || !clock.instant().isBefore(job.expiresAt()))throw new IllegalArgumentException("Exact native pending export required");
        var values=new HashMap<String,Object>();values.put("reservation",reservation);values.put("id",job.id().toString());values.put("command",job.commandId().toString());values.put("subject",job.subjectId());values.put("scope",job.scopeType());values.put("scopeId",job.scopeId());
        values.put("request",job.request());values.put("requestHash",sha(job.requestHash()));values.put("execution",job.execution());values.put("inputHash",sha(job.inputHash()));values.put("expires",civil(job.expiresAt()));
        values.put("originTraceparent", originTraceparent);
        values.put("deliveryState", synchronous ? "SYNC_OPEN" : null);
        one(jdbc.update("INSERT INTO pbac_export_job(id,command_id,subject_id,scope_type,scope_id,storage_reservation_bytes,request_document,request_hash,execution_document,input_hash,status,expires_at,origin_traceparent,delivery_state) VALUES(:id,:command,:subject,:scope,:scopeId,:reservation,:request,:requestHash,:execution,:inputHash,'PREPARING',:expires,:originTraceparent,:deliveryState)",values));
    }
    String deliveryState(Job locked) {
        transaction();
        return jdbc.queryForObject("SELECT delivery_state FROM pbac_export_job WHERE id=:id FOR UPDATE",
            Map.of("id", locked.id().toString()), String.class);
    }
    void recordDelivery(Job locked, String previous, String next) {
        transaction();
        var parameters = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
            .addValue("id", locked.id().toString()).addValue("epoch", locked.leaseToken())
            .addValue("status", locked.status()).addValue("previous", previous).addValue("next", next);
        one(jdbc.update("""
            UPDATE pbac_export_job SET delivery_state=:next
            WHERE id=:id AND lease_token=:epoch AND status=:status AND delivery_state <=> :previous
            """, parameters));
    }
    void attach(Job job,UUID delegation,Instant originalUntil){
        transaction();if(!clock.instant().isBefore(originalUntil) || originalUntil.isAfter(job.expiresAt()))throw new IllegalArgumentException("Original native authority deadline required");
        one(jdbc.update("UPDATE pbac_export_job SET delegation_id=:delegate,authority_until=:until,status='PENDING' WHERE id=:id AND status='PREPARING' AND delegation_id IS NULL",
            Map.of("delegate",delegation.toString(),"until",civil(originalUntil),"id",job.id().toString())));
    }
    Job claim(Job locked,UUID worker,Duration duration){
        transaction();Instant now=clock.instant();if(duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofMinutes(2))>0 || locked.delegationId()==null || locked.authorityUntil()==null
            || !now.isBefore(locked.authorityUntil()) || !now.isBefore(locked.expiresAt()) || !locked.status().equals("PENDING")||locked.leaseToken()!=0||locked.leaseOwner()!=null)throw new IllegalStateException("Native export lease cannot be claimed");
        Instant until=min(now.plus(duration),min(locked.authorityUntil(),locked.expiresAt()));long next=Math.addExact(locked.leaseToken(),1);
        one(jdbc.update("UPDATE pbac_export_job SET status='RUNNING',lease_owner=:worker,lease_token=:token,lease_until=:until,file_key=NULL,file_sha256=NULL,file_size=NULL,manifest_sha256=NULL,row_count=0 WHERE id=:id AND lease_token=:old AND (delivery_state IS NULL OR delivery_state='SYNC_OPEN')",
            Map.of("worker",worker.toString(),"token",next,"until",civil(until),"id",locked.id().toString(),"old",locked.leaseToken())));
        // First physical epoch starts from an empty fixed plan. An expired RUNNING epoch is independently failed and cleaned.
        if(jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=:id FOR SHARE",Map.of("id",locked.id().toString()),Long.class)!=0||jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact WHERE job_id=:id FOR SHARE",Map.of("id",locked.id().toString()),Long.class)!=0)throw new IllegalStateException("First native physical epoch must not adopt residual output");
        jdbc.update("UPDATE pbac_export_sheet SET last_row_id=NULL,rows_written=0,complete=FALSE WHERE job_id=:id",Map.of("id",locked.id().toString()));
        return lock(locked.id()).orElseThrow();
    }
    void requireLease(Job job,UUID worker,long token){
        transaction();Instant now=clock.instant();if(!job.status().equals("RUNNING") || !Objects.equals(job.leaseOwner(),worker) || job.leaseToken()!=token || token<1 || job.leaseUntil()==null || job.authorityUntil()==null
            || !now.isBefore(job.leaseUntil()) || !now.isBefore(job.authorityUntil()) || !now.isBefore(job.expiresAt()))throw new IllegalStateException("Current native export lease required");
    }
    void heartbeat(Job job,UUID worker,long token,Duration duration){
        requireLease(job,worker,token);if(duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofMinutes(2))>0)throw new IllegalArgumentException("Bounded export heartbeat required");
        Instant until=min(clock.instant().plus(duration),min(job.authorityUntil(),job.expiresAt()));
        one(jdbc.update("UPDATE pbac_export_job SET lease_until=:until WHERE id=:id AND status='RUNNING' AND lease_owner=:owner AND lease_token=:token",Map.of("until",civil(until),"id",job.id().toString(),"owner",worker.toString(),"token",token)));
    }
    void prepareUpload(Job job,UUID worker,long token,String hash,long bytes){
        requireLease(job,worker,token);if(bytes<1||bytes>1_073_741_824L)throw new IllegalArgumentException("Bounded closed native output required");
        one(jdbc.update("UPDATE pbac_export_job SET file_sha256=:hash,file_size=:bytes WHERE id=:id AND status='RUNNING' AND lease_owner=:owner AND lease_token=:token AND file_key IS NULL",
            Map.of("hash",sha(hash),"bytes",bytes,"id",job.id().toString(),"owner",worker.toString(),"token",token)));
    }
    void publish(Job job,UUID worker,long token,UUID artifact,String hash,long bytes,String manifest,long rows){
        requireLease(job,worker,token);if(bytes<1 || rows<0 || !Objects.equals(job.artifactId(),artifact) || !Objects.equals(job.fileSha256(),sha(hash)) || !Objects.equals(job.fileSize(),bytes))throw new IllegalStateException("Verified native artifact receipt required");
        one(jdbc.update("UPDATE pbac_export_job SET status='PUBLISHED',manifest_sha256=:manifest,row_count=:rows,lease_owner=NULL,lease_until=NULL WHERE id=:id AND status='RUNNING' AND lease_owner=:owner AND lease_token=:token AND (delivery_state IS NULL OR delivery_state='SYNC_OPEN')",
            Map.of("manifest",sha(manifest),"rows",rows,"id",job.id().toString(),"owner",worker.toString(),"token",token)));
    }
    private Job map(ResultSet rs)throws SQLException{return new Job(UUID.fromString(rs.getString("id")),UUID.fromString(rs.getString("command_id")),rs.getLong("subject_id"),rs.getString("scope_type"),nullableLong(rs,"scope_id"),rs.getString("request_document"),rs.getString("request_hash"),rs.getString("execution_document"),rs.getString("input_hash"),uuid(rs,"delegation_id"),rs.getString("status"),uuid(rs,"lease_owner"),rs.getLong("lease_token"),instant(rs,"lease_until"),instant(rs,"authority_until"),uuid(rs,"file_key"),rs.getString("file_sha256"),nullableLong(rs,"file_size"),rs.getString("manifest_sha256"),rs.getLong("row_count"),instant(rs,"expires_at"));}
    private Instant instant(ResultSet rs,String name)throws SQLException{LocalDateTime value=rs.getObject(name,LocalDateTime.class);return value==null?null:value.atZone(storedZone).toInstant();}
    private LocalDateTime civil(Instant value){return LocalDateTime.ofInstant(value,storedZone);}
    private static Long nullableLong(ResultSet rs,String name)throws SQLException{long value=rs.getLong(name);return rs.wasNull()?null:value;}
    private static UUID uuid(ResultSet rs,String name)throws SQLException{String value=rs.getString(name);return value==null?null:UUID.fromString(value);}
    private static String sha(String value){if(value==null || !value.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Canonical native receipt SHA required");return value;}
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
    private static void one(int changed){if(changed!=1)throw new IllegalStateException("Native export CAS lost");}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Native export owned repeatable-read transaction required");}
}
