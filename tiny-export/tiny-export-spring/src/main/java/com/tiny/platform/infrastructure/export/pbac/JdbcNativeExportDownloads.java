package com.tiny.platform.infrastructure.export.pbac;

import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A response certificate is immutable and carries its own original proof, not a session refresher. */
final class JdbcNativeExportDownloads {
    record Certificate(UUID id,UUID jobId,long actor,String scopeType,Long scopeId,UUID delegationId,String status,String descriptor,String artifactHash,String inputHash,Instant expiresAt){}
    private final NamedParameterJdbcTemplate jdbc;private final ZoneId zone;private final Clock clock;
    JdbcNativeExportDownloads(DataSource source,ZoneId zone,Clock clock){this.jdbc=new NamedParameterJdbcTemplate(source);this.zone=zone;this.clock=clock;}
    UUID jobId(UUID certificate){transaction();var rows=jdbc.query("SELECT job_id FROM pbac_export_download WHERE id=:id",Map.of("id",certificate.toString()),(rs,n)->UUID.fromString(rs.getString(1)));if(rows.size()!=1)throw new IllegalStateException("Native response certificate absent");return rows.getFirst();}
    Certificate lock(UUID id,UUID expectedJob){transaction();var rows=jdbc.query("SELECT * FROM pbac_export_download WHERE id=:id AND job_id=:job FOR UPDATE",Map.of("id",id.toString(),"job",expectedJob.toString()),(rs,n)->{
        long scope=rs.getLong("scope_id");Long scopeId=rs.wasNull()?null:scope;String delegate=rs.getString("delegation_id");
        return new Certificate(UUID.fromString(rs.getString("id")),UUID.fromString(rs.getString("job_id")),rs.getLong("subject_id"),rs.getString("scope_type"),scopeId,delegate==null?null:UUID.fromString(delegate),rs.getString("status"),rs.getString("descriptor_document"),rs.getString("artifact_sha256"),rs.getString("input_hash"),rs.getObject("expires_at",LocalDateTime.class).atZone(zone).toInstant());});
        if(rows.size()!=1 || !clock.instant().isBefore(rows.getFirst().expiresAt()))throw new IllegalStateException("Native response certificate absent or expired");return rows.getFirst();
    }
    void insert(Certificate value){
        transaction();if(value.actor()<1 || value.delegationId()!=null || !value.status().equals("PREPARING") || !clock.instant().isBefore(value.expiresAt()) || !(value.scopeType().equals("PLATFORM")&&value.scopeId()==null || value.scopeType().equals("TENANT")&&value.scopeId()!=null&&value.scopeId()>0) || !sha(value.inputHash()) || !sha(value.artifactHash()))throw new IllegalArgumentException("Exact immutable native response certificate required");
        if(jdbc.query("SELECT id FROM pbac_export_job WHERE id=:job FOR UPDATE",Map.of("job",value.jobId().toString()),(rs,n)->rs.getString(1)).size()!=1)throw new IllegalStateException("Locked native job required");
        Long retained=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_download WHERE job_id=:job",Map.of("job",value.jobId().toString()),Long.class);if(retained==null||retained>=32)throw new IllegalStateException("Native job response certificate retention budget exhausted");
        var params=new HashMap<String,Object>();params.put("id",value.id().toString());params.put("job",value.jobId().toString());params.put("actor",value.actor());params.put("scope",value.scopeType());params.put("scopeId",value.scopeId());params.put("descriptor",value.descriptor());params.put("hash",value.inputHash());params.put("artifact",value.artifactHash());params.put("expires",LocalDateTime.ofInstant(value.expiresAt(),zone));
        one(jdbc.update("INSERT INTO pbac_export_download(id,job_id,subject_id,scope_type,scope_id,status,descriptor_document,artifact_sha256,input_hash,expires_at) VALUES(:id,:job,:actor,:scope,:scopeId,'PREPARING',:descriptor,:artifact,:hash,:expires)",params));
    }
    void attach(Certificate value,UUID originalDelegate,Instant originalUntil){
        transaction();if(!clock.instant().isBefore(originalUntil) || originalUntil.isAfter(value.expiresAt()))throw new IllegalArgumentException("Original response evidence deadline required");
        one(jdbc.update("UPDATE pbac_export_download SET delegation_id=:delegate,expires_at=:expires,status='READY' WHERE id=:id AND status='PREPARING' AND delegation_id IS NULL",Map.of("delegate",originalDelegate.toString(),"expires",LocalDateTime.ofInstant(originalUntil,zone),"id",value.id().toString())));
    }
    void verified(Certificate value){transaction();if(value.delegationId()==null || !Set.of("READY","VERIFIED").contains(value.status()))throw new IllegalStateException("Original response proof required");if(value.status().equals("READY"))one(jdbc.update("UPDATE pbac_export_download SET status='VERIFIED' WHERE id=:id AND status='READY' AND delegation_id=:delegate",Map.of("id",value.id().toString(),"delegate",value.delegationId().toString())));}
    record Verification(String document,Instant validUntil){}
    Verification verification(Certificate value){
        transaction();var rows=jdbc.query("SELECT verification_document,verified_until FROM pbac_export_download WHERE id=:id FOR SHARE",Map.of("id",value.id().toString()),(rs,n)->new Verification(rs.getString(1),rs.getObject(2,LocalDateTime.class)==null?null:rs.getObject(2,LocalDateTime.class).atZone(zone).toInstant()));
        if(rows.size()!=1)return null;Verification result=rows.getFirst();return result.document()==null||result.validUntil()==null?null:result;
    }
    void recordVerification(Certificate value,String document,Instant until){
        transaction();if(document==null||document.length()>65536||!clock.instant().isBefore(until)||until.isAfter(value.expiresAt()))throw new IllegalArgumentException("Bounded trusted current manifest verification required");
        one(jdbc.update("UPDATE pbac_export_download SET verification_document=:document,verified_until=:until,status='VERIFIED' WHERE id=:id AND delegation_id=:delegate AND status IN ('READY','VERIFIED')",Map.of("document",document,"until",LocalDateTime.ofInstant(until,zone),"id",value.id().toString(),"delegate",value.delegationId().toString())));
    }
    boolean firstOutput(Certificate value){
        transaction();return jdbc.update("UPDATE pbac_export_download SET first_output_at=:now WHERE id=:id AND delegation_id=:delegate AND status='VERIFIED' AND first_output_at IS NULL",Map.of("now",LocalDateTime.ofInstant(clock.instant(),zone),"id",value.id().toString(),"delegate",value.delegationId().toString()))==1;
    }
    Optional<Long> close(JdbcNativeExportJobs.Job job, UUID id, boolean delivered) {
        transaction();
        var parameters = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
            .addValue("id", id.toString()).addValue("job", job.id().toString())
            .addValue("scope", job.scopeType()).addValue("scopeId", job.scopeId())
            .addValue("hash", job.fileSha256());
        String exact = """
            WHERE id=:id AND job_id=:job AND scope_type=:scope AND scope_id <=> :scopeId
            AND artifact_sha256=:hash AND delegation_id IS NOT NULL
            """;
        String eligible = delivered
            ? " AND status='VERIFIED' AND first_output_at IS NOT NULL"
            : " AND status IN ('READY','VERIFIED')";
        var actors = jdbc.query("SELECT subject_id FROM pbac_export_download " + exact + eligible
            + " FOR UPDATE", parameters, (rs, n) -> rs.getLong(1));
        if (actors.isEmpty()) return Optional.empty();
        one(jdbc.update("""
            UPDATE pbac_export_download SET status='EXPIRED',verification_document=NULL,verified_until=NULL
            """ + exact + eligible, parameters));
        return Optional.of(actors.getFirst());
    }
    private static boolean sha(String value){return value!=null&&value.matches("[a-f0-9]{64}");}
    private static void one(int rows){if(rows!=1)throw new IllegalStateException("Native response certificate CAS lost");}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Native response certificate requires owned repeatable-read transaction");}
}
