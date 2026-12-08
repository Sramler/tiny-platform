package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.util.*;

/** Explicit claims per sheet/field; no permission-prefix inference or projection-as-authority. */
final class NativeExportProofs {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final NativeExportDocuments documents;
    NativeExportProofs(NativeExportDocuments documents,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);this.documents=documents;}
    String mode(JdbcNativeExportJobs.Job job){Object raw=documents.decode(job.execution());if(!(raw instanceof Map<?,?> map) || !map.keySet().equals(Set.of("version","mode","requestHash","ranges")) || !Set.of("SYNC","ASYNC").contains(map.get("mode")))throw new IllegalStateException("Exact native export execution mode required");return (String)map.get("mode");}
    List<DelegationAuthority.Binding> job(JdbcNativeExportJobs.Job job){
        var request=documents.readRequest(job.request());var result=new ArrayList<DelegationAuthority.Binding>();boolean platform=job.scopeType().equals("PLATFORM");boolean downloadIntent=!mode(job).equals("ASYNC");
        for(int n=0;n<request.sheets().size();n++){
            String id="job/"+job.id()+"/"+n;
            for(String verb:List.of("submit","execute","publish"))result.add(binding(job.subjectId(),job.scopeType(),job.scopeId(),platform,verb,id,job.inputHash()));
            if(downloadIntent)result.add(binding(job.subjectId(),job.scopeType(),job.scopeId(),platform,"download",id,job.inputHash()));
            var sheet = request.sheets().get(n);
            new NativeExportDatasetCatalog().require(sheet.dataset(), platform).validate(sheet);
            if (NativeExportDatasetCatalog.requiresFieldAuthorization(platform, sheet.dataset())) {
                for(String field:sheet.fields())result.add(binding(job.subjectId(),job.scopeType(),job.scopeId(),platform,"field",id+"/"+field,job.inputHash()));
            }
        }
        return DelegationAuthority.checkedBindings(result);
    }
    List<List<DelegationAuthority.Binding>> sheetClaims(JdbcNativeExportJobs.Job job){
        var all=job(job);var request=documents.readRequest(job.request());var groups=new ArrayList<List<DelegationAuthority.Binding>>();
        for(int n=0;n<request.sheets().size();n++){
            String reference="job/"+job.id()+"/"+n;var exact=new HashSet<String>();exact.add(reference);for(String field:request.sheets().get(n).fields())exact.add(reference+"/"+field);
            var selected=all.stream().filter(binding->exact.contains(binding.resourceId())).toList();
            if(selected.isEmpty())throw new IllegalStateException("Exact original sheet closure required");groups.add(DelegationAuthority.checkedBindings(selected));
        }
        if(groups.stream().mapToInt(List::size).sum()!=all.size())throw new IllegalStateException("Sheet claims do not partition original job closure");return List.copyOf(groups);
    }
    List<DelegationAuthority.Binding> download(JdbcNativeExportJobs.Job job,JdbcNativeExportDownloads.Certificate certificate){
        if(!job.id().equals(certificate.jobId()) || !job.scopeType().equals(certificate.scopeType()) || !Objects.equals(job.scopeId(),certificate.scopeId()))throw new IllegalArgumentException("Exact native response scope required");
        var request=documents.readRequest(job.request());var result=new ArrayList<DelegationAuthority.Binding>();boolean platform=job.scopeType().equals("PLATFORM");
        for(int n=0;n<request.sheets().size();n++){
            String id="download/"+certificate.id()+"/"+n;result.add(binding(certificate.actor(),certificate.scopeType(),certificate.scopeId(),platform,"download",id,certificate.inputHash()));
            var sheet = request.sheets().get(n);
            new NativeExportDatasetCatalog().require(sheet.dataset(), platform).validate(sheet);
            if (NativeExportDatasetCatalog.requiresFieldAuthorization(platform, sheet.dataset())) {
                for(String field:sheet.fields())result.add(binding(certificate.actor(),certificate.scopeType(),certificate.scopeId(),platform,"field",id+"/"+field,certificate.inputHash()));
            }
        }
        return DelegationAuthority.checkedBindings(result);
    }
    private DelegationAuthority.Binding binding(long actor,String scope,Long scopeId,boolean platform,String verb,String id,String hash){return new DelegationAuthority.Binding(actor,scope,scopeId,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("native-export-job"),id,"0",hash);}
}
