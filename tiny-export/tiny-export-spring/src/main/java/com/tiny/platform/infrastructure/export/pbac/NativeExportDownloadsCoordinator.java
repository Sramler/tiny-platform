package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** New downloads acquire independent original proof; immediate responses derive the submission's explicit download intent. */
final class NativeExportDownloadsCoordinator {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final TransactionTemplate tx;private final JdbcNativeExportJobs jobs;private final JdbcNativeExportDownloads downloads;
    private final NativeExportDocuments documents;private final NativeExportProofs claims;private final NativeExportManifestVerifier verifier;
    private final NativeExportRowAuthority rowAuthority;private final DelegationAuthority delegations;private final NativeExportMutationAudit audit;private final Clock clock;
    NativeExportDownloadsCoordinator(DataSource source,PlatformTransactionManager manager,ZoneId zone,Clock clock,NativeExportDocuments documents,
        NativeExportManifestVerifier verifier,NativeExportRowAuthority rowAuthority,DelegationAuthority delegations,NativeExportMutationAudit audit,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);tx.setTimeout(60);
        jobs=new JdbcNativeExportJobs(source,zone,clock);downloads=new JdbcNativeExportDownloads(source,zone,clock);this.documents=documents;claims=new NativeExportProofs(documents,registry);this.verifier=verifier;this.rowAuthority=rowAuthority;this.delegations=delegations;this.audit=audit;this.clock=clock;
    }
    NativeExportCommands.Download fresh(UUID id){
        var stamp=VerifiedCredentialContext.current();Instant now=clock.instant();
        if(stamp==null||stamp.kind()!=VerifiedCredentialContext.Kind.REQUEST||!now.isBefore(stamp.authenticationUntil())||!now.isBefore(stamp.authorityUntil()))throw new IllegalStateException("Verified current request required for independent native download");
        return tx.execute(status->{
            var job=published(id);if(!job.scopeType().equals(stamp.scopeType())||!Objects.equals(job.scopeId(),stamp.scopeId()))throw new IllegalStateException("Download cannot switch original dataset scope");
            boolean platform=job.scopeType().equals("PLATFORM");var scope=new NativeExportRowAuthority.Scope(stamp.subjectId(),platform,stamp.scopeId(),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":stamp.scopeId().toString()));
            var trusted=rowAuthority.trustedRequestFacts(stamp);
            var original=verifier.originalRanges(job);var request=documents.readRequest(job.request());var ranges=new ArrayList<PolicyModel.Condition>();
            for(int n=0;n<request.sheets().size();n++){var dataset=new NativeExportDatasetCatalog().require(request.sheets().get(n).dataset(),platform);ranges.add(new PolicyModel.All(List.of(original.get(n),rowAuthority.initialRange(scope,dataset,trusted))));}
            Instant until=min(clock.instant().plusSeconds(60),min(job.expiresAt(),min(stamp.authenticationUntil(),stamp.authorityUntil())));
            var certificate=insert(job,stamp.subjectId(),ranges,until);var proof=delegations.capture(claims.download(job,certificate),certificate.id(),NativeExportRowAuthority.WORKLOAD);
            downloads.attach(certificate,proof.id(),min(until,proof.evidence().expiresAt()));var attached=downloads.lock(certificate.id(),job.id());audit.record(attached.actor(),attached.scopeType(),attached.scopeId(),id,"DOWNLOAD_AUTHORIZED","certificate="+attached.id());return response(job,attached);
        });
    }
    NativeExportCommands.Download submitted(UUID id){return tx.execute(status->{
        var job=published(id);if(claims.mode(job).equals("ASYNC"))throw new IllegalStateException("Background export did not capture immediate download intent");
        // Derivation revalidates all original parent sources and original factors. No request snapshot is minted here.
        var certificate=insert(job,job.subjectId(),verifier.originalRanges(job),min(clock.instant().plusSeconds(60),min(job.expiresAt(),job.authorityUntil())));
        var child=delegations.derive(job.delegationId(),claims.download(job,certificate),certificate.id(),NativeExportRowAuthority.WORKLOAD);
        downloads.attach(certificate,child.id(),min(certificate.expiresAt(),child.evidence().expiresAt()));var attached=downloads.lock(certificate.id(),job.id());audit.record(attached.actor(),attached.scopeType(),attached.scopeId(),id,"DOWNLOAD_DERIVED","certificate="+attached.id());return response(job,attached);
    });}
    void finishDelivery(UUID id, UUID certificateId, boolean synchronous, boolean delivered) {
        Objects.requireNonNull(id);
        if (certificateId == null && (delivered || !synchronous)) {
            throw new IllegalArgumentException("Exact response certificate required for delivery completion");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Native delivery completion owns its transaction");
        }
        tx.executeWithoutResult(status -> {
            var job = jobs.lock(id).orElseThrow();
            if (!Set.of("PENDING", "RUNNING", "PUBLISHED").contains(job.status())) return;
            if (synchronous && !"SYNC".equals(claims.mode(job))) {
                throw new IllegalStateException("Immediate delivery requires an original synchronous job");
            }
            long actor = job.subjectId();
            if (certificateId != null) {
                if (!"PUBLISHED".equals(job.status())) return;
                var closed = downloads.close(job, certificateId, delivered);
                if (closed.isEmpty()) return; // A previous callback, or retirement, already closed this certificate.
                actor = closed.get();
            }

            String previous = jobs.deliveryState(job);
            if (delivered && !"DELIVERED".equals(previous)) {
                jobs.recordDelivery(job, previous, "DELIVERED");
            } else if (!delivered && synchronous && "SYNC_OPEN".equals(previous)) {
                jobs.recordDelivery(job, previous, "SYNC_INTERRUPTED");
            } else if (certificateId == null) {
                return;
            }
            audit.record(actor, job.scopeType(), job.scopeId(), id,
                delivered ? "DOWNLOAD_COMPLETED" : "DOWNLOAD_INTERRUPTED",
                "certificate=" + certificateId + ",physicalEpoch=" + job.leaseToken());
        });
    }
    private JdbcNativeExportJobs.Job published(UUID id){
        var job=jobs.lock(id).orElseThrow();
        if(!job.status().equals("PUBLISHED")||job.artifactId()==null||job.fileSha256()==null||
            job.fileSize()==null||job.manifestSha256()==null||!clock.instant().isBefore(job.expiresAt())) {
            throw new IllegalStateException("Native publication receipt required; legacy jobs cannot be adopted");
        }
        String delivery = jobs.deliveryState(job);
        if ("DELIVERED".equals(delivery) || "SYNC_INTERRUPTED".equals(delivery)) {
            throw new IllegalStateException("Native export delivery is already closed");
        }
        return job;
    }
    private JdbcNativeExportDownloads.Certificate insert(JdbcNativeExportJobs.Job job,long actor,List<PolicyModel.Condition> conditions,Instant until){
        var request=documents.readRequest(job.request());var ranges=new ArrayList<Map<String,Object>>();var codec=new PolicyReleaseCodec();
        for(int n=0;n<conditions.size();n++){String document=new String(codec.encodeCondition(conditions.get(n)),java.nio.charset.StandardCharsets.UTF_8);ranges.add(Map.of("sheet",n,"dataset",request.sheets().get(n).dataset(),"condition",documents.decode(document),"rangeHash",documents.documentHash(document)));}
        var descriptor=new LinkedHashMap<String,Object>();descriptor.put("version",1);descriptor.put("jobId",job.id().toString());descriptor.put("actor",Long.toString(actor));descriptor.put("scopeType",job.scopeType());descriptor.put("scopeId",job.scopeId()==null?null:job.scopeId().toString());descriptor.put("originalInputHash",job.inputHash());descriptor.put("artifactId",job.artifactId().toString());descriptor.put("artifactHash",job.fileSha256());descriptor.put("artifactBytes",job.fileSize());descriptor.put("manifestHash",job.manifestSha256());descriptor.put("ranges",ranges);
        String json=documents.encode(descriptor);var certificate=new JdbcNativeExportDownloads.Certificate(UUID.randomUUID(),job.id(),actor,job.scopeType(),job.scopeId(),null,"PREPARING",json,job.fileSha256(),documents.documentHash(json),until);downloads.insert(certificate);return certificate;
    }
    private NativeExportCommands.Download response(JdbcNativeExportJobs.Job job,JdbcNativeExportDownloads.Certificate certificate){return new NativeExportCommands.Download(job.id(),certificate.id(),documents.readRequest(job.request()).fileName()+".xlsx",job.fileSize(),certificate.expiresAt());}
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
}
