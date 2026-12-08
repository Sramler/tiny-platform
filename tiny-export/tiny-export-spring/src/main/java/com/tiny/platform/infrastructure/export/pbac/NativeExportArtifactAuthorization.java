package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.export.core.NativeExportArtifactStore;
import com.tiny.platform.tenantmanagement.application.TenantQuotaPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Source/credential/policy/lease fences belong to the DB checkpoint. Network output starts after commit. */
final class NativeExportArtifactAuthorization implements NativeExportArtifactFence {
    // A completed row check may be reused briefly by the next download chunk.
    private static final Duration DOWNLOAD_VERIFICATION_REUSE = Duration.ofSeconds(1);
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final JdbcTemplate jdbc;private final TenantQuotaPolicy quotas;private final TransactionTemplate tx;private final JdbcNativeExportJobs jobs;private final JdbcNativeExportDownloads downloads;
    private final DelegationAuthority delegations;private final NativeExportProofs claims;private final NativeExportManifestVerifier verifier;
    private final JdbcNativeExportWatermarks watermarks;private final JdbcPolicyReleaseStore releases;private final NativeExportDocuments documents;private final Clock clock;private final NativeExportMutationAudit audit;
    NativeExportArtifactAuthorization(DataSource source,PlatformTransactionManager manager,ZoneId zone,Clock clock,
        DelegationAuthority delegations,NativeExportManifestVerifier verifier,JdbcNativeExportWatermarks watermarks,JdbcPolicyReleaseStore releases,NativeExportDocuments documents,NativeExportMutationAudit audit,TenantQuotaPolicy quotas,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);
        this.jdbc=new JdbcTemplate(source);this.quotas=Objects.requireNonNull(quotas);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);tx.setTimeout(60);
        jobs=new JdbcNativeExportJobs(source,zone,clock);downloads=new JdbcNativeExportDownloads(source,zone,clock);this.delegations=delegations;this.verifier=verifier;this.watermarks=watermarks;this.releases=releases;this.documents=documents;this.clock=clock;this.audit=audit;claims=new NativeExportProofs(documents,registry);
    }
    @Override public <T>T write(NativeExportArtifactStore.Write reference,Phase phase,long additionalBytes,Work<T> work)throws Exception {
        if(phase==Phase.DOWNLOAD)throw new IllegalArgumentException("Download requires immutable response certificate");
        if(additionalBytes<0||additionalBytes>1048576||phase==Phase.PUBLISH&&additionalBytes!=0)throw new IllegalArgumentException("Exact bounded chunk increment required");
        return run(work,()->{
            var job=jobs.lockAfterTenant(reference.jobId(),reference.scopeType(),reference.scopeId()).orElseThrow();jobs.requireLease(job,reference.leaseOwner(),reference.leaseToken());
            if(job.scopeType().equals("TENANT"))quotas.assertStorageQuotaAvailable(job.scopeId(),additionalBytes,"native-export-"+phase.name().toLowerCase(java.util.Locale.ROOT));
            var prepared=phase==Phase.PUBLISH?verifier.prepare(job):null;
            var original=delegations.revalidate(job.delegationId(),claims.job(job),NativeExportRowAuthority.WORKLOAD,phase==Phase.PUBLISH?DelegationAuthority.Stage.FINAL_COMMIT:DelegationAuthority.Stage.CHECKPOINT);
            jobs.heartbeat(job,reference.leaseOwner(),reference.leaseToken(),Duration.ofSeconds(90));
            String manifest=null;
            if(phase==Phase.PUBLISH){var verified=verifier.verify(job,new NativeExportManifestVerifier.Proof(job.delegationId(),claims.job(job),verifier.originalRanges(job)),DelegationAuthority.Stage.FINAL_COMMIT,prepared);manifest=verified.manifest();}
            if(job.fileSha256()==null||job.fileSize()==null)throw new IllegalStateException("Closed output hash and byte receipt required");
            Instant now=clock.instant();Instant outputUntil=min(now.plusSeconds(5),min(job.authorityUntil(),original.evidence().expiresAt()));
            guard(min(job.authorityUntil(),original.evidence().expiresAt()));
            return new Bound(job.expiresAt(),job.fileSha256(),job.fileSize(),manifest,job.artifactId(),now,outputUntil);
        });
    }
    @Override public <T>T read(NativeExportArtifactStore.Read reference,Work<T> work)throws Exception {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native output checkpoint cannot inherit outer transaction");
        boolean forceFull=false;NativeExportManifestVerifier.Prepared prepared=null;
        for(int attempt=0;attempt<3;attempt++){
            boolean full=forceFull;var preparedReceipt=prepared;
            try{return run(bound->{T result=work.execute(bound);var job=jobs.lock(reference.jobId()).orElseThrow();var certificate=downloads.lock(reference.downloadId(),job.id());if(downloads.firstOutput(certificate))audit.record(certificate.actor(),certificate.scopeType(),certificate.scopeId(),job.id(),"DOWNLOAD_STARTED","certificate="+certificate.id()+",artifact="+job.artifactId()+",sha256="+job.fileSha256());return result;},()->readBound(reference,full,preparedReceipt));}
            catch(NeedPrepared missing){prepared=tx.execute(status->{var job=jobs.lock(reference.jobId()).orElseThrow();if(!job.status().equals("PUBLISHED"))throw new IllegalStateException("Published immutable manifest required");return verifier.prepare(job);});forceFull=true;if(attempt==2)throw missing;}
            catch(JdbcNativeExportWatermarks.Changed changed){forceFull=true;prepared=null;if(attempt==2)throw changed;}
        }
        throw new IllegalStateException("Native current manifest retry budget exceeded");
    }
    private static final class NeedPrepared extends IllegalStateException{NeedPrepared(){super("Prepare immutable published manifest before fenced current-policy checkpoint");}}
    private Bound readBound(NativeExportArtifactStore.Read reference,boolean forceFull,NativeExportManifestVerifier.Prepared prepared){
        var job=jobs.lock(reference.jobId()).orElseThrow();var certificate=downloads.lock(reference.downloadId(),job.id());
        if(!job.status().equals("PUBLISHED")||certificate.delegationId()==null||!Set.of("READY","VERIFIED").contains(certificate.status()))throw new IllegalStateException("Published native artifact and original download proof required");
        var original=delegations.revalidate(certificate.delegationId(),claims.download(job,certificate),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.CHECKPOINT);
        Instant until=min(certificate.expiresAt(),original.evidence().expiresAt());guard(until);
        long epoch=releases.readActiveForExecution().epoch();
        var stored=downloads.verification(certificate);Map<JdbcNativeExportWatermarks.Key,Long> verifiedMarks=null;
        if(stored!=null&&!forceFull){
            Map<String,Object> document=documents.object(stored.document());
            if(!validReceiptFields(document)||!Objects.equals(document.get("manifestHash"),job.manifestSha256())||integer(document.get("rowCount"))!=job.rowCount()||integer(document.get("policyEpoch"))!=epoch||!clock.instant().isBefore(stored.validUntil()))throw new JdbcNativeExportWatermarks.Changed();
            verifiedMarks=marks(document.get("watermarks"),job);watermarks.checkFast(verifiedMarks);
            until=min(until,receiptAuthorityUntil(document,stored.validUntil()));
        }
        if(verifiedMarks==null){
            if(prepared==null)throw new NeedPrepared();
            var verified=verifier.verify(job,new NativeExportManifestVerifier.Proof(certificate.delegationId(),claims.download(job,certificate),downloadRanges(certificate,job)),DelegationAuthority.Stage.CHECKPOINT,prepared);
            if(!verified.manifest().equals(job.manifestSha256())||verified.rows()!=job.rowCount())throw new IllegalStateException("Current rows differ from published manifest");
            until=min(until,verified.until());
            Instant reuseUntil=min(until,clock.instant().plus(DOWNLOAD_VERIFICATION_REUSE));
            var document=Map.of("version",2,"authorityUntil",until.toString(),"manifestHash",verified.manifest(),"rowCount",verified.rows(),"policyEpoch",verified.policyEpoch(),"watermarks",verified.watermarks().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e->Map.of("dataset",e.getKey().dataset(),"scopeKey",e.getKey().scopeKey(),"revision",e.getValue())).toList());
            downloads.recordVerification(certificate,documents.encode(document),reuseUntil);
        }
        Instant now=clock.instant();Instant chunkUntil=min(until,now.plusSeconds(5));guard(until);
        return new Bound(until,job.fileSha256(),job.fileSize(),job.manifestSha256(),job.artifactId(),now,chunkUntil);
    }
    private static boolean validReceiptFields(Map<String,Object> document){
        long version=integer(document.get("version"));
        return version==1 && document.keySet().equals(Set.of("version","manifestHash","rowCount","policyEpoch","watermarks"))
                || version==2 && document.keySet().equals(Set.of("version","authorityUntil","manifestHash","rowCount","policyEpoch","watermarks"));
    }
    static Instant receiptAuthorityUntil(Map<String,Object> document,Instant reuseUntil){
        if(integer(document.get("version"))==1)return reuseUntil;
        if(!(document.get("authorityUntil") instanceof String value))throw new IllegalStateException("Exact download authority deadline required");
        Instant authorityUntil=Instant.parse(value);
        if(authorityUntil.isBefore(reuseUntil))throw new IllegalStateException("Download reuse exceeds its authority");
        return authorityUntil;
    }
    List<PolicyModel.Condition> downloadRanges(JdbcNativeExportDownloads.Certificate certificate,JdbcNativeExportJobs.Job job){
        var descriptor=documents.object(certificate.descriptor());Object raw=descriptor.get("ranges");var request=documents.readRequest(job.request());
        if(!(raw instanceof List<?> ranges)||ranges.size()!=request.sheets().size())throw new IllegalStateException("Original download range document required");
        var result=new ArrayList<PolicyModel.Condition>();
        for(int n=0;n<ranges.size();n++){
            if(!(ranges.get(n) instanceof Map<?,?> range)||!range.keySet().equals(Set.of("sheet","dataset","condition","rangeHash"))||integer(range.get("sheet"))!=n||!request.sheets().get(n).dataset().equals(range.get("dataset")))throw new IllegalStateException("Exact original response dataset range required");
            String condition=documents.encode(range.get("condition"));if(!documents.documentHash(condition).equals(range.get("rangeHash")))throw new IllegalStateException("Original response range hash differs");
            result.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().decodeCondition(condition.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        return List.copyOf(result);
    }
    private Map<JdbcNativeExportWatermarks.Key,Long> marks(Object raw,JdbcNativeExportJobs.Job job){
        if(!(raw instanceof List<?> list)||list.isEmpty()||list.size()>2)throw new IllegalStateException("Bounded server dataset generation receipt required");
        String scope=job.scopeType().equals("PLATFORM")?"PLATFORM":"TENANT:"+job.scopeId();var result=new TreeMap<JdbcNativeExportWatermarks.Key,Long>();
        for(Object value:list){if(!(value instanceof Map<?,?> entry)||!entry.keySet().equals(Set.of("dataset","scopeKey","revision"))||!scope.equals(entry.get("scopeKey"))||!(entry.get("dataset") instanceof String dataset))throw new IllegalStateException("Server generation receipt scope differs");long revision=integer(entry.get("revision"));if(revision<1||result.put(new JdbcNativeExportWatermarks.Key(dataset,scope),revision)!=null)throw new IllegalStateException("Dataset generation receipt duplicates");}
        Set<String> expected=new HashSet<>();for(var sheet:documents.readRequest(job.request()).sheets())expected.add(sheet.dataset());if(!result.keySet().stream().map(JdbcNativeExportWatermarks.Key::dataset).collect(java.util.stream.Collectors.toSet()).equals(expected))throw new IllegalStateException("Dataset generation receipt incomplete");return Map.copyOf(result);
    }
    private static long integer(Object value){if(!(value instanceof Number number))throw new IllegalStateException("Exact server integral receipt required");return new java.math.BigDecimal(number.toString()).longValueExact();}
    private static final class WorkFailure extends RuntimeException {WorkFailure(Exception cause){super(cause);}}
    private <T>T run(Work<T> work,java.util.function.Supplier<Bound> bound)throws Exception {
        try{return tx.execute(status->{Bound verified=bound.get();try{return work.execute(verified);}catch(Exception failed){throw new WorkFailure(failed);}});}
        catch(WorkFailure failed){throw (Exception)failed.getCause();}
    }
    private void guard(Instant until){if(!clock.instant().isBefore(until))throw new IllegalStateException("Original native export authority expired");TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw new IllegalStateException("Native export authority expired before checkpoint commit");}});}
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
}
