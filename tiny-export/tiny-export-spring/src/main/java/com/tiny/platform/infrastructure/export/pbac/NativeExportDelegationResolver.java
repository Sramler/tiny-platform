package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Immutable job/sheet/field bindings; a worker never supplies actor, scope, selected fields or range. */
final class NativeExportDelegationResolver implements DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final JdbcNativeExportJobs jobs;private final NamedParameterJdbcTemplate jdbc;private final NativeExportDocuments documents;private final Clock clock;private final JdbcNativeExportDownloads downloads;
    NativeExportDelegationResolver(DataSource source,ZoneId storedZone,NativeExportDocuments documents,Clock clock,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);this.jobs=new JdbcNativeExportJobs(source,storedZone,clock);this.jdbc=new NamedParameterJdbcTemplate(source);this.documents=documents;this.clock=clock;this.downloads=new JdbcNativeExportDownloads(source,storedZone,clock);}
    
    private Set<String> ownedActions(){var result=new HashSet<String>();for(boolean platform:List.of(true,false))for(String verb:List.of("submit","execute","publish","download","field"))result.add(((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));return Set.copyOf(result);}
    @Override public Set<String> actions(){return ownedActions();}
    @Override public boolean usesOwningTransactionTimeout() { return true; }
    @Override public boolean usesAdmittedCredentialLifetime(String workload) {
        return NativeExportRowAuthority.WORKLOAD.equals(workload);
    }
    private record Locked(JdbcNativeExportJobs.Job job,int sheet,String field,String verb,boolean platform,com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet definition,JdbcNativeExportDownloads.Certificate certificate){}
    private record SheetKey(UUID job,int sheet) {}
    private final class Batch {
        private final Map<UUID,JdbcNativeExportJobs.Job> jobRows=new HashMap<>();
        private final Map<UUID,UUID> responseJobs=new HashMap<>();
        private final Map<UUID,JdbcNativeExportDownloads.Certificate> certificates=new HashMap<>();
        private final Map<UUID,com.tiny.platform.infrastructure.export.core.NativeExportRequest> requests=new HashMap<>();
        private final Map<UUID,Object> executions=new HashMap<>(),descriptors=new HashMap<>();
        private final Map<SheetKey,List<List<String>>> ranges=new HashMap<>();
        private final Map<List<Object>,String> definitionHashes=new HashMap<>();
        JdbcNativeExportJobs.Job job(UUID id){return jobRows.computeIfAbsent(id,key->{var row=jobs.lock(key).orElseThrow(()->new IllegalStateException("Native export job absent"));if(!documents.documentHash(row.request()).equals(row.requestHash())||!documents.documentHash(row.execution()).equals(row.inputHash())||!clock.instant().isBefore(row.expiresAt())||Set.of("FAILED","EXPIRED").contains(row.status()))throw new IllegalStateException("Native export immutable authority binding differs");return row;});}
    }
    private Locked locked(DelegationAuthority.Binding binding){return locked(binding,new Batch());}
    private Locked locked(DelegationAuthority.Binding binding,Batch batch){
        if(!actions().contains(binding.action()) || !("native-export-job").equals(binding.resourceType()) || !"0".equals(binding.resourceRevision()))throw new IllegalArgumentException("Registered immutable native export binding required");
        String[] parts=binding.resourceId().split("/",-1);if(parts.length<3 || parts.length>4 || !Set.of("job","download").contains(parts[0]) || !parts[2].matches("0|[1-9][0-9]?"))throw new IllegalArgumentException("Canonical native export sheet reference required");
        UUID id=UUID.fromString(parts[1]);if(!id.toString().equals(parts[1]))throw new IllegalArgumentException("Canonical export identity required");
        boolean response=parts[0].equals("download");UUID jobId=response?batch.responseJobs.computeIfAbsent(id,downloads::jobId):id;
        var job=batch.job(jobId);boolean platform=job.scopeType().equals("PLATFORM");
        var certificate=response?batch.certificates.computeIfAbsent(id,key->downloads.lock(key,jobId)):null;
        if(!job.scopeType().equals(binding.scopeType()) || !Objects.equals(job.scopeId(),binding.scopeId())
            || !clock.instant().isBefore(job.expiresAt()))throw new IllegalStateException("Native export immutable authority binding differs");
        if(certificate==null){if(job.subjectId()!=binding.subjectId() || !job.inputHash().equals(binding.inputHash()))throw new IllegalStateException("Original native job actor/input differs");}
        else {
            if(!job.status().equals("PUBLISHED") || certificate.actor()!=binding.subjectId() || !certificate.scopeType().equals(binding.scopeType()) || !Objects.equals(certificate.scopeId(),binding.scopeId())
                || !certificate.inputHash().equals(binding.inputHash()) || !documents.documentHash(certificate.descriptor()).equals(certificate.inputHash()) || !certificate.artifactHash().equals(job.fileSha256()))throw new IllegalStateException("Original response descriptor differs");
            Object value=batch.descriptors.computeIfAbsent(certificate.id(),ignored->documents.decode(certificate.descriptor()));
            if(!(value instanceof Map<?,?> descriptor) || !descriptor.keySet().equals(Set.of("version","jobId","actor","scopeType","scopeId","originalInputHash","artifactId","artifactHash","artifactBytes","manifestHash","ranges"))
                || !(descriptor.get("version") instanceof Number version) || new java.math.BigDecimal(version.toString()).intValueExact()!=1
                || !job.id().toString().equals(descriptor.get("jobId")) || !Long.toString(certificate.actor()).equals(descriptor.get("actor")) || !job.inputHash().equals(descriptor.get("originalInputHash"))
                || !job.scopeType().equals(descriptor.get("scopeType")) || !Objects.equals(job.scopeId()==null?null:job.scopeId().toString(),descriptor.get("scopeId"))
                || job.artifactId()==null || !job.artifactId().toString().equals(descriptor.get("artifactId")) || !job.fileSha256().equals(descriptor.get("artifactHash")) || !job.manifestSha256().equals(descriptor.get("manifestHash"))
                || !(descriptor.get("artifactBytes") instanceof Number size) || new java.math.BigDecimal(size.toString()).longValueExact()!=job.fileSize())throw new IllegalStateException("Response descriptor exceeds published original artifact");
        }
        String verb=binding.action().substring(binding.action().lastIndexOf(':')+1);
        if(!binding.action().equals(((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())))throw new IllegalArgumentException("Native export action scope differs");
        var request=batch.requests.computeIfAbsent(job.id(),ignored->documents.readRequest(job.request()));int sheet=Integer.parseInt(parts[2]);if(sheet>=request.sheets().size())throw new IllegalArgumentException("Native export sheet absent");
        String field=parts.length==4?parts[3]:null;
        if(response && !Set.of("field","download").contains(verb))throw new IllegalArgumentException("Response certificate cannot execute export work");
        if(verb.equals("field")?(field==null || !request.sheets().get(sheet).fields().contains(field)):field!=null)throw new IllegalArgumentException("Native field binding differs from immutable selected fields");
        return new Locked(job,sheet,field,verb,platform,request.sheets().get(sheet),certificate);
    }
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        return resource(binding,locked(binding));
    }
    private Resource resource(DelegationAuthority.Binding binding,Locked locked){var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("id"))))),new PolicyModel.Text(locked.job().id().toString()));facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("ownerId"))))),new PolicyModel.Text(Long.toString(locked.job().subjectId())));
        if(!locked.platform())facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),new PolicyModel.Text(locked.job().scopeId().toString()));
        facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("dataset"))))),new PolicyModel.Text(locked.definition().dataset()));if(locked.field()!=null)facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("field"))))),new PolicyModel.Text(locked.field()));
        return new Resource(("export.native."+((locked.platform())?"platform":"tenant")+"."+(locked.verb())),binding.resourceId(),"0",binding.inputHash(),facts);
    }
    @Override public List<SourceRange> sourceRanges(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        return ranges(locked(binding),new Batch());
    }
    private String definitionHash(Locked locked, Batch batch) {
        var sheet = locked.definition();
        boolean documentStatus = NativeExportDatasetCatalog.usesDocumentStatus(sheet);
        return batch.definitionHashes.computeIfAbsent(List.of(sheet.dataset(),documentStatus),
                key -> new NativeExportDatasetCatalog().require(sheet.dataset(),locked.platform())
                        .definitionHash(documents,documentStatus));
    }
    private List<SourceRange> ranges(Locked locked,Batch batch){if(!Set.of("execute","publish","download").contains(locked.verb()))return List.of();
        var rows=batch.ranges.computeIfAbsent(new SheetKey(locked.job().id(),locked.sheet()),ignored->jdbc.query("SELECT dataset,range_document,range_sha256 FROM pbac_export_sheet WHERE job_id=:id AND sheet_no=:sheet FOR SHARE",Map.of("id",locked.job().id().toString(),"sheet",locked.sheet()),(rs,n)->List.of(rs.getString(1),rs.getString(2),rs.getString(3))));
        if(rows.size()!=1 || !rows.getFirst().get(0).equals(locked.definition().dataset()) || !documents.documentHash(rows.getFirst().get(1)).equals(rows.getFirst().get(2)))throw new IllegalStateException("Original dataset range receipt differs");
        Object document=batch.executions.computeIfAbsent(locked.job().id(),ignored->documents.decode(locked.job().execution()));
        if(!(document instanceof Map<?,?> execution) || !execution.keySet().equals(Set.of("version","mode","requestHash","ranges")) || !(execution.get("version") instanceof Number version) || new java.math.BigDecimal(version.toString()).intValueExact()!=1 || !Set.of("SYNC","ASYNC").contains(execution.get("mode")) || !locked.job().requestHash().equals(execution.get("requestHash")) || !(execution.get("ranges") instanceof List<?> ranges))throw new IllegalStateException("Immutable native execution document invalid");
        var expected=ranges.stream().filter(value->value instanceof Map<?,?> entry && entry.get("sheet") instanceof Number number && new java.math.BigDecimal(number.toString()).intValueExact()==locked.sheet()).toList();
        if(expected.size()!=1 || !(expected.getFirst() instanceof Map<?,?> selected) || !selected.keySet().equals(Set.of("sheet","dataset","rangeHash","definitionHash")) || !locked.definition().dataset().equals(selected.get("dataset")) || !rows.getFirst().get(2).equals(selected.get("rangeHash")) || !definitionHash(locked,batch).equals(selected.get("definitionHash")))throw new IllegalStateException("Range differs from original hashed execution document");
        PolicyModel.Condition proposed=new PolicyReleaseCodec().decodeCondition(rows.getFirst().get(1).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if(locked.certificate()!=null){
            Object raw=documents.object(locked.certificate().descriptor()).get("ranges");
            if(!(raw instanceof List<?> responseRanges)||responseRanges.size()!=batch.requests.computeIfAbsent(locked.job().id(),ignored->documents.readRequest(locked.job().request())).sheets().size()||!(responseRanges.get(locked.sheet()) instanceof Map<?,?> responseRange)||!responseRange.keySet().equals(Set.of("sheet","dataset","condition","rangeHash"))||!(responseRange.get("sheet") instanceof Number number)||new java.math.BigDecimal(number.toString()).intValueExact()!=locked.sheet()||!locked.definition().dataset().equals(responseRange.get("dataset")))throw new IllegalStateException("Original response range differs");
            String condition=documents.encode(responseRange.get("condition"));if(!documents.documentHash(condition).equals(responseRange.get("rangeHash")))throw new IllegalStateException("Original response range hash differs");
            proposed=new PolicyReleaseCodec().decodeCondition(condition.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String verb=locked.definition().dataset().equals("user")?"user-row":"usage-row";
        return List.of(new SourceRange(((registry).requireExecutionPoints(switch(String.valueOf((locked.platform())) + "|" + String.valueOf((verb))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),proposed));
    }
    @Override public Map<DelegationAuthority.Binding,Resolved> resolveBatch(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage){
        Objects.requireNonNull(stage);bindings=DelegationAuthority.checkedBindings(bindings);var batch=new Batch();var result=new LinkedHashMap<DelegationAuthority.Binding,Resolved>();
        for(var binding:bindings){if(!actions().contains(binding.action())||result.containsKey(binding))throw new IllegalArgumentException("Unique export owner bindings required");var locked=locked(binding,batch);result.put(binding,new Resolved(resource(binding,locked),ranges(locked,batch)));}
        return Map.copyOf(result);
    }
    @Override public boolean admitsDerived(List<DelegationAuthority.Binding> parent,DelegationAuthority.Binding child){
        var locked=locked(child);if(locked.certificate()==null || !Set.of("download","field").contains(locked.verb()) || locked.certificate().actor()!=locked.job().subjectId())return false;
        String expected="job/"+locked.job().id()+"/"+locked.sheet()+(locked.field()==null?"":"/"+locked.field());
        return parent.stream().anyMatch(original->original.action().equals(child.action()) && original.resourceType().equals(child.resourceType()) && original.subjectId()==child.subjectId() && original.scopeType().equals(child.scopeType()) && Objects.equals(original.scopeId(),child.scopeId()) && original.resourceId().equals(expected) && original.resourceRevision().equals("0") && original.inputHash().equals(locked.job().inputHash()));
    }

}
