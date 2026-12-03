package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.tenantmanagement.application.port.TenantStorageUsageContributor;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Measures retained shared bytes, including expired artifacts awaiting actual deletion. */
public final class NativeExportStorageUsageContributor implements TenantStorageUsageContributor {
    private final JdbcTemplate jdbc;private final int maximumChunks;
    public NativeExportStorageUsageContributor(DataSource source,int maximumRetainedJobs){
        if(maximumRetainedJobs<1||maximumRetainedJobs>1024)throw new IllegalArgumentException("Explicit retained job bound required");
        maximumChunks=Math.multiplyExact(maximumRetainedJobs,1024);jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(10);
    }
    @Override public String contributionId(){return "export-artifact";}
    @Override public long retainedBytes(long tenantId){
        if(tenantId<=0)throw new IllegalArgumentException("Exact tenant required");
        if(!TransactionSynchronizationManager.isActualTransactionActive()
            ||!Integer.valueOf(java.sql.Connection.TRANSACTION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
            throw new IllegalStateException("Storage usage requires owned repeatable-read transaction");
        if(jdbc.query("SELECT id FROM tenant WHERE id=? FOR UPDATE",(rs,n)->rs.getLong(1),tenantId).size()!=1)throw new IllegalStateException("Exact storage tenant missing");
        long[] retained={0};int[] count={0};
        jdbc.query("SELECT OCTET_LENGTH(c.payload) FROM pbac_export_job j STRAIGHT_JOIN pbac_export_artifact a ON a.job_id=j.id STRAIGHT_JOIN pbac_export_artifact_chunk c ON c.artifact_id=a.id WHERE j.scope_type='TENANT' AND j.scope_id=? ORDER BY j.id,a.id,c.sequence_no LIMIT "+(maximumChunks+1)+" FOR SHARE",(org.springframework.jdbc.core.RowCallbackHandler)result->{
            if(++count[0]>maximumChunks)throw new IllegalStateException("Retained artifact count exceeds configured bound");
            long bytes=result.getLong(1);if(result.wasNull()||bytes<1||bytes>1048576)throw new IllegalStateException("Actual bounded chunk length required");retained[0]=Math.addExact(retained[0],bytes);
        },tenantId);
        return retained[0];
    }
}
