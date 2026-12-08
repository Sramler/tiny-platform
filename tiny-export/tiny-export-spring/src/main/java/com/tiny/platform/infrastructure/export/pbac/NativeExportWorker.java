package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.export.core.*;
import com.tiny.platform.infrastructure.export.service.SheetWriteModel;
import com.tiny.platform.infrastructure.export.util.HeaderBuilder;
import com.tiny.platform.infrastructure.export.writer.WriterAdapter;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Lease-bound generation. No DB transaction survives into writer/scratch acquisition, local disk or transport. */
final class NativeExportWorker {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final TransactionTemplate tx;private final JdbcNativeExportJobs jobs;private final JdbcNativeExportManifest manifests;
    private final JdbcNativeExportRows rows;private final NativeExportDocuments documents;private final NativeExportProofs claims;
    private final NativeExportRowAuthority authority;private final NativeExportManifestVerifier verifier;private final DelegationAuthority delegations;
    private final NativeExportFiles files;private final NativeExportArtifactStore artifacts;private final WriterAdapter writer;
    private final Map<String,AggregateStrategy> aggregates;private final NativeExportMutationAudit audit;private final JdbcTemplate jdbc;
    private final Clock clock;private final ZoneId zone;private final long maximumRows;private final UUID worker=UUID.randomUUID();
    private static final Duration LEASE=Duration.ofSeconds(90);
    private final NativeExportTechnicalOperations technical;
    private final NativeExportPhaseDiagnostics diagnostics;
    private final NativeExportReservations reservations;
    NativeExportWorker(DataSource source,PlatformTransactionManager manager,NativeExportDocuments documents,NativeExportRowAuthority authority,
        NativeExportManifestVerifier verifier,DelegationAuthority delegations,NativeExportFiles files,NativeExportArtifactStore artifacts,WriterAdapter writer,
        Map<String,AggregateStrategy> aggregates,NativeExportMutationAudit audit,Clock clock,ZoneId zone,long maximumRows,NativeExportTechnicalOperations technical,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){
        this(source, manager, documents, authority, verifier, delegations, files, artifacts, writer, aggregates, audit,
                clock, zone, maximumRows, technical, registry, 1_073_741_824L);
    }
    NativeExportWorker(DataSource source,PlatformTransactionManager manager,NativeExportDocuments documents,NativeExportRowAuthority authority,
        NativeExportManifestVerifier verifier,DelegationAuthority delegations,NativeExportFiles files,NativeExportArtifactStore artifacts,WriterAdapter writer,
        Map<String,AggregateStrategy> aggregates,NativeExportMutationAudit audit,Clock clock,ZoneId zone,long maximumRows,NativeExportTechnicalOperations technical,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry, long retentionBudget){this.registry=java.util.Objects.requireNonNull(registry);
        NativeExportCapacity.forMode(NativeExportCommands.Mode.SYNC, maximumRows);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);tx.setTimeout(60);
        jobs=new JdbcNativeExportJobs(source,zone,clock);manifests=new JdbcNativeExportManifest(source,documents.mapper(),zone,clock);rows=new JdbcNativeExportRows(source,clock,zone);
        this.technical=Objects.requireNonNull(technical);
        reservations = new NativeExportReservations(source, files.maximumBytes(), retentionBudget);
        diagnostics = new NativeExportPhaseDiagnostics(source, manager, clock, zone);this.documents=documents;claims=new NativeExportProofs(documents,registry);this.authority=authority;this.verifier=verifier;this.delegations=delegations;this.files=files;this.artifacts=artifacts;this.writer=writer;this.aggregates=Map.copyOf(aggregates);this.audit=audit;this.clock=clock;this.zone=zone;this.maximumRows=maximumRows;jdbc=new JdbcTemplate(source);
    }
    void executeDispatched(UUID id) throws Exception {
        diagnostics.attempt(id, NativeExportPhaseDiagnostics.Phase.DISPATCH, Set.of("PENDING"), null, 0, () -> execute(id));
    }
    void execute(UUID id)throws Exception {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native writer must not inherit an outer database transaction");
        JdbcNativeExportJobs.Job claimed=tx.execute(status->{var job=jobs.lock(id).orElseThrow();diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.DISPATCH);delegations.revalidate(job.delegationId(),claims.job(job),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.CLAIM);if(job.status().equals("PUBLISHED"))return job;var lease=jobs.claim(job,worker,LEASE);audit.record(job.subjectId(),job.scopeType(),job.scopeId(),id,"CLAIMED","lease="+lease.leaseToken());return lease;});
        if(claimed.status().equals("PUBLISHED"))return;
        UUID localKey=null;
        try{
            NativeExportRequest request=documents.readRequest(claimed.request());List<PolicyModel.Condition> ranges=tx.execute(status->verifier.originalRanges(jobs.lock(id).orElseThrow()));
            var sheetDelegations=tx.execute(status->{var job=jobs.lock(id).orElseThrow();jobs.requireLease(job,worker,claimed.leaseToken());
                UUID command=UUID.nameUUIDFromBytes(("native-export-sheet-delegations:"+id+":"+claimed.leaseToken()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return delegations.deriveBatch(job.delegationId(),claims.sheetClaims(job),command,NativeExportRowAuthority.WORKLOAD);});
            var jobLimit = NativeExportCapacity.forMode(NativeExportCommands.Mode.valueOf(claims.mode(claimed)), maximumRows);
            var reservedRows = new AtomicLong(tx.execute(status -> reservations.heldRows(id)));
            var total=new AtomicLong();var valueCells=new AtomicLong();var models=new ArrayList<SheetWriteModel>();
            for(int n=0;n<request.sheets().size();n++){
                int sheetNo=n;var sheetDelegation=sheetDelegations.get(n);var sheet=request.sheets().get(n);var dataset=new NativeExportDatasetCatalog().require(sheet.dataset(),claimed.scopeType().equals("PLATFORM"));var range=ranges.get(n);
                NativeExportRowIterator iterator=new NativeExportRowIterator(sheet,request.pageSize(),jobLimit.maxRows(),(after,limit,offset,position)->{
                    java.util.function.Supplier<List<JdbcNativeExportRows.Row>> readBatch = () -> tx.execute(status -> {
                        var job = jobs.lock(id).orElseThrow();
                        jobs.requireLease(job, worker, claimed.leaseToken());
                        jobs.heartbeat(job, worker, claimed.leaseToken(), LEASE);
                        return authority.execute(sheetDelegation.id(), sheetDelegation.bindings(), DelegationAuthority.Stage.CHECKPOINT,
                                dataset, range, context -> {
                            var verified = authority.verifyRows(context, rows.page(dataset, sheet, job.scopeId(), context.plan(),
                                    after, limit, offset));
                            long accumulated = Math.addExact(total.get(), verified.size());
                            long selectedCells = Math.addExact(valueCells.get(), Math.multiplyExact((long) verified.size(), sheet.fields().size()));
                            jobLimit.require(accumulated, selectedCells);
                            if (accumulated > reservedRows.get()) throw new NativeExportReservations.GrowthRequired(accumulated);
                            manifests.append(id, sheetNo, sheet.dataset(), position, verified);
                            recordRows(job, accumulated);
                            total.set(accumulated);
                            valueCells.set(selectedCells);
                            return verified;
                        });
                    });
                    try {
                        return readBatch.get();
                    } catch (NativeExportReservations.GrowthRequired growth) {
                        // The checkpoint rolled back before appending. Acquire GLOBAL before the job lock, then
                        // read and authorize the entire batch again. A full final-page probe needs no extra space.
                        long preferred = Math.min(jobLimit.maxRows(), Math.max(growth.rows, total.get() + 10_000));
                        reservedRows.set(tx.execute(status -> {
                            reservations.lockGlobal();
                            var job = jobs.lock(id).orElseThrow();
                            jobs.requireLease(job, worker, claimed.leaseToken());
                            return reservations.grow(id, growth.rows, preferred);
                        }));
                        return readBatch.get();
                    }
                },()->tx.executeWithoutResult(status->{var job=jobs.lock(id).orElseThrow();jobs.requireLease(job,worker,claimed.leaseToken());delegations.revalidate(sheetDelegation.id(),sheetDelegation.bindings(),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.CHECKPOINT);var receipts=manifests.sheets(id);manifests.complete(id,sheetNo,receipts.get(sheetNo).rows());}));
                AggregateStrategy aggregate=sheet.aggregate()==null?null:aggregates.get(sheet.aggregate());if(sheet.aggregate()!=null&&aggregate==null)throw new IllegalStateException("Registered aggregate disappeared");
                Map<String,Object> sum=new HashMap<>();
                Iterator<List<Object>> accumulating=new Iterator<>(){public boolean hasNext(){return iterator.hasNext();}public List<Object> next(){var values=iterator.next();if(aggregate!=null)for(int field=0;field<sheet.fields().size();field++){String name=sheet.fields().get(field);if(aggregate.isAggregate(name))sum.put(name,aggregate.accumulate(name,values.get(field),sum.get(name)));}return values;}};
                var headers=HeaderBuilder.build(sheet.columns().stream().map(NativeExportWorker::column).toList());
                models.add(new SheetWriteModel(sheet.name(),headers.head,accumulating,List.of(),sheet.fields(),aggregate,sum));
            }
            try(NativeExportFiles.Pending pending=files.create()){localKey=pending.key();writer.writeMultiSheet(guarded(pending.output(),claimed),List.copyOf(models));}
            NativeExportFiles.Staged staged=files.finishStaging(localKey);
            tx.executeWithoutResult(status->{var job=jobs.lock(id).orElseThrow();jobs.requireLease(job,worker,claimed.leaseToken());delegations.revalidate(job.delegationId(),claims.job(job),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.CHECKPOINT);jobs.prepareUpload(job,worker,claimed.leaseToken(),staged.sha256(),staged.size());});
            NativeExportArtifactStore.Write reference=new NativeExportArtifactStore.Write(id,worker,claimed.leaseToken(),claimed.scopeType(),claimed.scopeId());NativeExportArtifactStore.Receipt receipt;
            try(NativeExportFiles.Verified input=files.open(staged.key(),staged.sha256(),staged.size())){receipt=artifacts.stage(reference,input.input(),staged.sha256(),staged.size());}
            // Final source/PDP/row/hash/lease fence in artifact.seal joins this publication and audit transaction.
            for(int publicationAttempt=0;;publicationAttempt++){try{tx.executeWithoutResult(status->{var job=jobs.lockAfterTenant(id,claimed.scopeType(),claimed.scopeId()).orElseThrow();jobs.requireLease(job,worker,claimed.leaseToken());var manifest=verifier.receipt(job);
                try{artifacts.seal(reference,receipt,manifest.sha256());}catch(JdbcNativeExportWatermarks.Changed changed){throw changed;}catch(Exception rejected){throw new IllegalStateException("Native final publication rejected",rejected);}
                job=jobs.lock(id).orElseThrow();jobs.publish(job,worker,claimed.leaseToken(),receipt.artifactId(),receipt.sha256(),receipt.size(),manifest.sha256(),manifest.rows());
                audit.record(job.subjectId(),job.scopeType(),job.scopeId(),id,"PUBLISHED","artifact="+receipt.artifactId()+",sha256="+receipt.sha256()+",rows="+manifest.rows());
            });break;}catch(JdbcNativeExportWatermarks.Changed changed){if(publicationAttempt>=2)throw changed;}}
        }catch(Exception failure){
            try {
                long epoch = claimed.leaseToken();
                String owner = worker.toString();
                boolean failed = technical.retentionAttempt(id, Set.of("RUNNING"), owner, epoch,
                    () -> technical.fail(id, worker, epoch));
                if (failed && !Thread.currentThread().isInterrupted()) {
                    technical.retentionAttempt(id, Set.of("FAILED"), owner, epoch,
                        () -> technical.cleanup(id, epoch));
                }
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }finally{if(localKey!=null)files.delete(localKey);}
    }
    private java.io.OutputStream guarded(java.io.OutputStream output,JdbcNativeExportJobs.Job claimed){
        return new java.io.OutputStream(){long unchecked;Instant checked=clock.instant();
            private void checkpoint(int bytes)throws java.io.IOException {
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Native export output cancelled");
                if(!clock.instant().isBefore(claimed.authorityUntil()))throw new java.io.IOException("Original native generation authority expired");
                unchecked+=bytes;
                if(unchecked>=1_048_576||!clock.instant().isBefore(checked.plusSeconds(5))){
                    try{tx.executeWithoutResult(status->{var job=jobs.lock(claimed.id()).orElseThrow();jobs.requireLease(job,worker,claimed.leaseToken());delegations.revalidate(job.delegationId(),claims.job(job),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.CHECKPOINT);jobs.heartbeat(job,worker,claimed.leaseToken(),LEASE);});}
                    catch(RuntimeException revoked){throw new java.io.IOException("Current native generation authority rejected",revoked);}
                    unchecked=0;checked=clock.instant();
                }
            }
            public void write(int value)throws java.io.IOException{checkpoint(1);output.write(value);}
            public void write(byte[] bytes,int offset,int count)throws java.io.IOException{java.util.Objects.checkFromIndexSize(offset,count,bytes.length);for(int written=0;written<count;){int batch=Math.min(65_536,count-written);checkpoint(batch);output.write(bytes,offset+written,batch);written+=batch;}}
            public void flush()throws java.io.IOException{checkpoint(0);output.flush();}
        };
    }
    private void recordRows(JdbcNativeExportJobs.Job job,long count){
        jobs.requireLease(job,worker,job.leaseToken());
        if(count<job.rowCount()||count>maximumRows||jdbc.update("UPDATE pbac_export_job SET row_count=? WHERE id=? AND status='RUNNING' AND lease_owner=? AND lease_token=? AND row_count<=?",count,job.id().toString(),worker.toString(),job.leaseToken(),count)!=1)throw new IllegalStateException("Native export progress physical epoch drift");
    }
    private static ColumnNode column(NativeExportRequest.Column column){var node=new ColumnNode(column.title(),column.field(),column.children().stream().map(NativeExportWorker::column).toList());node.setMeta(column.metadata());return node;}
}
