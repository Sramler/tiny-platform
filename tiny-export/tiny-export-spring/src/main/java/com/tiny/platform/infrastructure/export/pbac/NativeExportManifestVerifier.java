package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Full locked current row/PDP proof. Callers retry changed watermarks only in a fresh transaction, at most three times. */
final class NativeExportManifestVerifier {
    record Proof(UUID delegation,List<DelegationAuthority.Binding> bindings,List<PolicyModel.Condition> ranges){}
    record Verified(String manifest,long rows,Instant until,long policyEpoch,Map<JdbcNativeExportWatermarks.Key,Long> watermarks){}
    private final JdbcNativeExportManifest manifests;private final JdbcNativeExportRows rows;
    private final NativeExportRowAuthority authority;private final JdbcNativeExportWatermarks watermarks;
    private final JdbcPolicyReleaseStore releases;private final NativeExportDocuments documents;private final NativeExportMutationAudit audit;
    NativeExportManifestVerifier(JdbcNativeExportManifest manifests,JdbcNativeExportRows rows,NativeExportRowAuthority authority,JdbcNativeExportWatermarks watermarks,JdbcPolicyReleaseStore releases,NativeExportDocuments documents,NativeExportMutationAudit audit){this.manifests=manifests;this.rows=rows;this.authority=authority;this.watermarks=watermarks;this.releases=releases;this.documents=documents;this.audit=Objects.requireNonNull(audit);}
    List<PolicyModel.Condition> originalRanges(JdbcNativeExportJobs.Job job){
        var request=documents.readRequest(job.request());var sheets=manifests.sheets(job.id());
        if(sheets.size()!=request.sheets().size())throw new IllegalStateException("Exact original native sheet ranges required");
        var result=new ArrayList<PolicyModel.Condition>();
        for(int n=0;n<sheets.size();n++){var sheet=sheets.get(n);if(sheet.number()!=n||!sheet.dataset().equals(request.sheets().get(n).dataset())||!documents.documentHash(sheet.range()).equals(sheet.rangeHash()))throw new IllegalStateException("Original export range changed");result.add(new PolicyReleaseCodec().decodeCondition(sheet.range().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        return List.copyOf(result);
    }
    /** Private metadata receipt is never an authorization decision and cannot be supplied by an HTTP caller. */
    static final class Prepared {
        private final UUID job;private final long lease;private final String inputHash;private final List<JdbcNativeExportManifest.Sheet> sheets;
        private final Receipt receipt;private final Instant until;
        private Prepared(JdbcNativeExportJobs.Job job,List<JdbcNativeExportManifest.Sheet> sheets,Receipt receipt,Instant until){this.job=job.id();this.lease=job.leaseToken();this.inputHash=job.inputHash();this.sheets=List.copyOf(sheets);this.receipt=receipt;this.until=until;}
    }
    private record PublicationDigest(NativeExportManifestVerifier owner, Prepared value)
            implements TransactionSynchronization {}
    Prepared prepare(JdbcNativeExportJobs.Job job){
        var request=documents.readRequest(job.request());manifests.requireComplete(job.id(),request.sheets().size());var sheets=manifests.sheets(job.id());
        if(job.leaseToken()<1||sheets.stream().anyMatch(sheet->!sheet.complete()||sheet.leaseToken()!=job.leaseToken()))throw new IllegalStateException("Complete same-lease immutable manifest required");
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof PublicationDigest cached && cached.owner() == this) {
                var value = cached.value();
                if (job.id().equals(value.job) && job.leaseToken() == value.lease
                        && job.inputHash().equals(value.inputHash) && sheets.equals(value.sheets)) {
                    return value;
                }
            }
        }
        var digest=new NativeExportDigest.Manifest();Instant minimum=job.expiresAt();
        for(int sheet=0;sheet<sheets.size();sheet++){long after=-1,next=0;while(true){var batch=manifests.digestBatch(job.id(),sheet,after,JdbcNativeExportManifest.DIGEST_READ_ROWS);if(batch.isEmpty())break;for(var entry:batch){if(entry.position()!=next++)throw new IllegalStateException("Manifest positions differ");digest.append(sheet,entry.position(),entry.rowId(),entry.revision(),entry.digest());minimum=min(minimum,entry.validUntil());after=entry.position();}}if(next!=sheets.get(sheet).rows())throw new IllegalStateException("Manifest digest count differs");}
        return new Prepared(job,sheets,new Receipt(digest.finish(),digest.rows()),minimum);
    }
    Verified verify(JdbcNativeExportJobs.Job job,Proof proof,DelegationAuthority.Stage stage){return verify(job,proof,stage,prepare(job));}
    Verified verify(JdbcNativeExportJobs.Job job,Proof proof,DelegationAuthority.Stage stage,Prepared prepared){
        var request=documents.readRequest(job.request());
        if(!job.id().equals(prepared.job)||job.leaseToken()!=prepared.lease||!job.inputHash().equals(prepared.inputHash)||!manifests.sheets(job.id()).equals(prepared.sheets))throw new IllegalStateException("Prepared immutable manifest belongs to another lease or input");
        if(proof.ranges().size()!=request.sheets().size())throw new IllegalStateException("Exact per-sheet proof ranges required");
        boolean platform=job.scopeType().equals("PLATFORM");String scope=platform?"PLATFORM":"TENANT:"+job.scopeId();
        var keys=request.sheets().stream().map(sheet->new JdbcNativeExportWatermarks.Key(sheet.dataset(),scope)).distinct().sorted().toList();
        var initial=watermarks.observe(keys);var minimum=new AtomicReference<>(min(job.expiresAt(),prepared.until));
        long epoch=releases.readActiveForExecution().epoch();var policies=new ArrayList<NativeExportRowAuthority.SheetPolicy>();
        for(int n=0;n<request.sheets().size();n++)policies.add(new NativeExportRowAuthority.SheetPolicy(new NativeExportDatasetCatalog().require(request.sheets().get(n).dataset(),platform),proof.ranges().get(n)));
        authority.executePlans(proof.delegation(),proof.bindings(),stage,policies,contexts->{
            for(int n=0;n<request.sheets().size();n++){
                var context=contexts.get(n);var current=rows.authorizedUnchangedManifestAggregate(policies.get(n).dataset(),request.sheets().get(n),job.scopeId(),context.plan(),job.id(),n);
                if(current.rows()!=prepared.sheets.get(n).rows())throw new IllegalStateException("Current policy or row epochs exclude captured manifest rows");
                minimum.set(min(minimum.get(),min(context.until(),current.validUntil())));
                var predicate=documents.documentHash(documents.encode(Map.of("predicate",context.plan().predicate(),"parameters",context.plan().parameters())));
                audit.record(context.scope().actor(),job.scopeType(),job.scopeId(),job.id(),"ROW_MANIFEST_VERIFIED","sheet="+n+",expected="+prepared.sheets.get(n).rows()+",actual="+current.rows()+",manifest="+prepared.receipt.sha256()+",predicate="+predicate+",policyEpoch="+epoch+",lease="+job.leaseToken());
            }
            return null;
        });
        var current=watermarks.sealAfterRows(initial);authority.requireBeforeCommit(minimum.get());
        return new Verified(prepared.receipt.sha256(),prepared.receipt.rows(),minimum.get(),epoch,current);
    }
    record Receipt(String sha256,long rows){}
    Receipt receipt(JdbcNativeExportJobs.Job job){
        // The publication fence joins this transaction. Its policy check can use the
        // digest of the complete manifest already locked here by prepare.
        var prepared = prepare(job);
        TransactionSynchronizationManager.registerSynchronization(new PublicationDigest(this, prepared));
        return prepared.receipt;
    }
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
}
