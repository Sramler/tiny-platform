package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Production command composition; projection IDs, caller ownership and legacy files never grant permission. */
final class NativeExportCommandsImpl implements NativeExportCommands {
    private final NativeExportWorker worker;private final NativeExportDownloadsCoordinator downloads;
    private final NativeExportArtifactStore artifacts;private final JdbcNativeExportJobs jobs;private final JdbcNativeExportDownloads certificates;private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final NativeExportDocuments documents;
    NativeExportCommandsImpl(DataSource source,PlatformTransactionManager manager,ZoneId zone,Clock clock,NativeExportDocuments documents,
        NativeExportWorker worker,NativeExportDownloadsCoordinator downloads,NativeExportArtifactStore artifacts){
        this.worker=worker;this.downloads=downloads;this.artifacts=artifacts;this.documents=documents;jobs=new JdbcNativeExportJobs(source,zone,clock);certificates=new JdbcNativeExportDownloads(source,zone,clock);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(10);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);tx.setTimeout(30);
    }
    public void execute(UUID id){try{worker.execute(id);}catch(RuntimeException failed){throw failed;}catch(Exception failed){throw new IllegalStateException("Native export generation failed",failed);}}
    public Download prepareDownload(UUID id){return downloads.fresh(id);}
    public Download prepareSubmittedDownload(UUID id){return downloads.submitted(id);}
    @Override public void finishDelivery(UUID id, UUID certificateId, boolean synchronous, boolean delivered) {
        downloads.finishDelivery(id, certificateId, synchronous, delivered);
    }
    public void transfer(Download certificate,NativeExportOutput destination)throws Exception {
        Objects.requireNonNull(certificate);Objects.requireNonNull(destination);
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native transfer owns checkpoint transactions");
        try{
            var receipt=tx.execute(status->{
                var job=jobs.lock(certificate.jobId()).orElseThrow();var stored=certificates.lock(certificate.certificateId(),job.id());
                if(!job.status().equals("PUBLISHED")||stored.delegationId()==null||!certificate.authorityUntil().equals(stored.expiresAt())||destination.finalOutputUntil().isAfter(stored.expiresAt())||certificate.bytes()!=job.fileSize()||!certificate.fileName().equals(documents.readRequest(job.request()).fileName()+".xlsx"))throw new IllegalStateException("Exact persisted native response certificate required");
                var chunks=jdbc.query("SELECT chunk_count FROM pbac_export_artifact WHERE id=? AND job_id=? AND state='SEALED' FOR SHARE",(rs,n)->rs.getInt(1),job.artifactId().toString(),job.id().toString());if(chunks.size()!=1)throw new IllegalStateException("Shared native artifact manifest absent");
                return new NativeExportArtifactStore.Receipt(job.artifactId(),job.id(),job.fileSha256(),job.fileSize(),chunks.getFirst());
            });
            artifacts.transfer(new NativeExportArtifactStore.Read(certificate.jobId(),certificate.certificateId()),receipt,destination);
        }catch(Exception failed){destination.cancel(failed);throw failed;}
    }
}
