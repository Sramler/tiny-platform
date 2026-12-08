package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.infrastructure.export.core.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Submission writes only immutable, original-proof-bound native intent. */
final class NativeExportCapture {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.micrometer.tracing.Tracer tracer;
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final TransactionTemplate tx;private final JdbcNativeExportJobs jobs;private final JdbcNativeExportManifest manifests;
    private final NamedParameterJdbcTemplate jdbc;private final NativeExportDocuments documents;private final NativeExportProofs claims;
    private final NativeExportDatasetCatalog datasets;private final NativeExportRowAuthority rowAuthority;private final DelegationAuthority delegations;
    private final NativeExportMutationAudit audit;private final Clock clock;private final ZoneId zone;private final Set<String> aggregates;
    private final long maximumRows;
    private final NativeExportReservations reservations;
    private final int systemLimit,actorLimit,retainedLimit,retainedActorLimit;
    NativeExportCapture(DataSource source,PlatformTransactionManager manager,NativeExportDocuments documents,NativeExportRowAuthority rowAuthority,
        DelegationAuthority delegations,NativeExportMutationAudit audit,Clock clock,ZoneId zone,Set<String> aggregates,int systemLimit,int actorLimit,int retainedLimit,int retainedActorLimit,long retentionBudget,long maximumFileBytes,long maximumRows,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);
        if(systemLimit<1 || systemLimit>32 || actorLimit<1 || actorLimit>systemLimit)throw new IllegalArgumentException("Bounded native export capacity required");
        if(retainedLimit<systemLimit||retainedLimit>1024||retainedActorLimit<actorLimit||retainedActorLimit>retainedLimit||maximumFileBytes<1024||maximumFileBytes>1_073_741_824L)throw new IllegalArgumentException("Bounded retained export capacity required");
        NativeExportCapacity.forMode(NativeExportCommands.Mode.ASYNC, maximumRows);
        this.reservations = new NativeExportReservations(source, maximumFileBytes, retentionBudget);
        this.maximumRows=maximumRows;this.retainedLimit=retainedLimit;this.retainedActorLimit=retainedActorLimit;
        this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);tx.setTimeout(60);
        this.jobs=new JdbcNativeExportJobs(source,zone,clock);this.manifests=new JdbcNativeExportManifest(source,documents.mapper(),zone,clock);this.jdbc=new NamedParameterJdbcTemplate(source);
        this.documents=documents;this.claims=new NativeExportProofs(documents,registry);this.datasets=new NativeExportDatasetCatalog();this.rowAuthority=rowAuthority;this.delegations=delegations;this.audit=audit;
        this.clock=clock;this.zone=zone;this.aggregates=Set.copyOf(aggregates);this.systemLimit=systemLimit;this.actorLimit=actorLimit;
    }
    long maximumRows() { return maximumRows; }
    NativeExportCommands.Submitted submit(NativeExportCommands.Submit command){return submitPrepared(command,UUID.randomUUID());}
    NativeExportCommands.Submitted submitPrepared(NativeExportCommands.Submit command,UUID reservedJobId){
        return submitPrepared(command, reservedJobId, 0);
    }
    NativeExportCommands.Submitted submitPrepared(NativeExportCommands.Submit command, UUID reservedJobId,
                                                   long requestAuthorizedRows) {
        Objects.requireNonNull(reservedJobId);
        var stamp=VerifiedCredentialContext.current();Instant now=clock.instant();
        if(stamp==null || stamp.kind()!=VerifiedCredentialContext.Kind.REQUEST || !now.isBefore(stamp.authenticationUntil()) || !now.isBefore(stamp.authorityUntil()) || !Set.of("PLATFORM","TENANT").contains(stamp.scopeType()))throw new IllegalStateException("Current verified native request identity required");
        boolean platform=stamp.scopeType().equals("PLATFORM");var scope=new NativeExportRowAuthority.Scope(stamp.subjectId(),platform,stamp.scopeId(),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":stamp.scopeId().toString()));
        var trusted=rowAuthority.trustedRequestFacts(stamp);
        String request=documents.encode(documents.request(command.request())),requestHash=documents.documentHash(request);
        for(var sheet:command.request().sheets()){datasets.require(sheet.dataset(),platform).validate(sheet);if(sheet.aggregate()!=null&&!aggregates.contains(sheet.aggregate()))throw new IllegalArgumentException("Registered native aggregate required");}
        return tx.execute(status->{
            lockCapacity(stamp.subjectId(),stamp.scopeType(),stamp.scopeId());
            var retry=jobs.byCommand(command.commandId());
            if(retry.isPresent()){
                var existing=retry.get();if(existing.subjectId()!=stamp.subjectId() || !existing.scopeType().equals(stamp.scopeType()) || !Objects.equals(existing.scopeId(),stamp.scopeId()) || !existing.requestHash().equals(requestHash) || !claims.mode(existing).equals(command.mode().name()) || existing.delegationId()==null)throw new IllegalStateException("Native command identity/scope/input differs");
                delegations.revalidate(existing.delegationId(),claims.job(existing),NativeExportRowAuthority.WORKLOAD,DelegationAuthority.Stage.FINAL_COMMIT);return submitted(existing);
            }
            var limit = NativeExportCapacity.forMode(command.mode(), maximumRows);
            capacity(stamp.subjectId(),stamp.scopeType(),stamp.scopeId());
            UUID id=reservedJobId;var ranges=new ArrayList<Map<String,Object>>();var documentsBySheet=new ArrayList<String>();
            var sheetRanges = selectedRanges(command.request().sheets(),
                    key -> rowAuthority.initialSubmissionRange(scope, datasets.require(key, platform), trusted));
            var checks = new ArrayList<NativeExportRowAuthority.SheetPolicy>();
            var definitionHashes=new HashMap<List<Object>,String>();
            for(int n=0;n<command.request().sheets().size();n++){
                var sheet = command.request().sheets().get(n);
                var condition = sheetRanges.get(n);
                checks.add(new NativeExportRowAuthority.SheetPolicy(datasets.require(sheet.dataset(), platform), condition));
                String range=new String(new PolicyReleaseCodec().encodeCondition(condition),StandardCharsets.UTF_8);String rangeHash=documents.documentHash(range);documentsBySheet.add(range);
                ranges.add(Map.of("sheet",n,"dataset",sheet.dataset(),"rangeHash",rangeHash,"definitionHash",definitionHashes.computeIfAbsent(List.of(sheet.dataset(),NativeExportDatasetCatalog.usesDocumentStatus(sheet)),key->datasets.require(sheet.dataset(),platform).definitionHash(documents,NativeExportDatasetCatalog.usesDocumentStatus(sheet)))));
            }
            String execution=documents.encode(Map.of("version",1,"mode",command.mode().name(),"requestHash",requestHash,"ranges",ranges));String hash=documents.documentHash(execution);
            var pending=new JdbcNativeExportJobs.Job(id,command.commandId(),stamp.subjectId(),stamp.scopeType(),stamp.scopeId(),request,requestHash,execution,hash,null,"PREPARING",null,0,null,null,null,null,null,null,0,clock.instant().plus(Duration.ofDays(7)));
            jobs.insert(pending,reservations.fixedBytes(),command.mode() == NativeExportCommands.Mode.ASYNC
                    ? com.tiny.platform.tracing.TaskTrace.capture(tracer) : null,command.mode() == NativeExportCommands.Mode.SYNC);for(int n=0;n<ranges.size();n++)manifests.sheet(id,n,command.request().sheets().get(n).dataset(),documentsBySheet.get(n),(String)ranges.get(n).get("rangeHash"));
            var delegated=delegations.capture(claims.job(pending),command.commandId(),NativeExportRowAuthority.WORKLOAD);jobs.attach(pending,delegated.id(),delegated.evidence().expiresAt());
            var rowReader=new JdbcNativeExportRows(jdbc.getJdbcTemplate().getDataSource(),clock,zone);
            long selectedRows = rowAuthority.executePlans(delegated.id(), claims.job(pending),
                    DelegationAuthority.Stage.DISPATCH, checks, contexts -> {
                long totalRows = 0, totalCells = 0;
                var counts = rowReader.budgetCounts();
                for (int n=0; n<contexts.size(); n++) {
                    var context = contexts.get(n);
                    var sheet = command.request().sheets().get(n);
                    long count = counts.countForSheet(context.dataset(), sheet, stamp.scopeId(), context.plan(),
                            command.request().pageSize());
                    totalRows = Math.addExact(totalRows, count);
                    totalCells = Math.addExact(totalCells, Math.multiplyExact(count, sheet.fields().size()));
                    limit.require(totalRows, totalCells);
                }
                return totalRows;
            });
            if (requestAuthorizedRows > 0 && selectedRows == 0) {
                throw new org.springframework.security.access.AccessDeniedException("后台导出服务未获准读取所选记录");
            }
            reservations.grow(id, selectedRows, selectedRows);
            audit.record(pending.subjectId(),pending.scopeType(),pending.scopeId(),id,"SUBMITTED",hash);
            return submitted(jobs.lock(id).orElseThrow());
        });
    }
    static List<PolicyModel.Condition> selectedRanges(List<NativeExportRequest.Sheet> sheets,
            Function<String, PolicyModel.Condition> loadOriginal) {
        var originalByDataset = new HashMap<String, PolicyModel.Condition>();
        var ranges = new ArrayList<PolicyModel.Condition>(sheets.size());
        for (var sheet : sheets) {
            var original = originalByDataset.computeIfAbsent(sheet.dataset(), loadOriginal);
            var selection = original;
            if ("demo_export_usage".equals(sheet.dataset())) {
                String product = JdbcNativeExportRows.exactTextFilter(sheet, "productCode");
                if (product != null) {
                    var productCode = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "productCode");
                    selection = new PolicyModel.All(List.of(original,
                            new PolicyModel.Equal(productCode, new PolicyModel.Text(product))));
                }
            }
            ranges.add(selection);
        }
        return List.copyOf(ranges);
    }
    private void lockCapacity(long actor,String scope,Long scopeId){
        reservations.lockGlobal();
        String key=scope+":"+(scopeId==null?"platform":scopeId)+":"+actor;
        jdbc.update("INSERT IGNORE INTO pbac_export_capacity(slot_key) VALUES(:key)",Map.of("key",key));
        jdbc.queryForList("SELECT slot_key FROM pbac_export_capacity WHERE slot_key=:key FOR UPDATE",Map.of("key",key));
    }
    private void capacity(long actor,String scope,Long scopeId){

        var parameters=new HashMap<String,Object>();parameters.put("now",LocalDateTime.ofInstant(clock.instant(),zone));parameters.put("actor",actor);parameters.put("scope",scope);parameters.put("scopeId",scopeId);
        // An expired physical lease cannot be renewed or publish output. Only the
        // storage booking stays charged until the independent cleanup succeeds.
        String active = """
                 (status IN ('PREPARING','PENDING') OR (status='RUNNING' AND lease_until>:now))
                 AND (authority_until IS NULL OR authority_until>:now) AND expires_at>:now
                """;
        // Read current leases under the capacity fence, even if preparation opened an older RR snapshot.
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job WHERE" + active + " FOR SHARE",
                parameters, Long.class);
        Long owned = jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job WHERE" + active
                + " AND subject_id=:actor AND scope_type=:scope AND scope_id<=>:scopeId FOR SHARE",
                parameters, Long.class);
        if (total == null || owned == null) throw new IllegalStateException("Active native export counts required");
        if (total >= systemLimit || owned >= actorLimit) {
            throw new NativeExportRetentionCapacityExceeded(NativeExportRetentionCapacityExceeded.Reason.ACTIVE_JOB_LIMIT);
        }
        // Count jobs that can still produce output or have a published file.
        // Abandoned and failed tasks continue to consume the byte budget below.
        String retainedJobs = " WHERE storage_reservation_bytes>0 AND (status='PUBLISHED' OR (" + active + "))";
        Long retained = jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job" + retainedJobs + " FOR SHARE",
                parameters, Long.class);
        Long actorRetained = jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job" + retainedJobs
                + " AND subject_id=:actor AND scope_type=:scope AND scope_id<=>:scopeId FOR SHARE", parameters, Long.class);
        if (retained == null || actorRetained == null) throw new IllegalStateException("Retained native export counts required");
        if (retained >= retainedLimit || actorRetained >= retainedActorLimit) {
            throw new NativeExportRetentionCapacityExceeded(NativeExportRetentionCapacityExceeded.Reason.RETAINED_JOB_LIMIT);
        }
        reservations.requireFileSpace();
    }
    private static NativeExportCommands.Submitted submitted(JdbcNativeExportJobs.Job job){return new NativeExportCommands.Submitted(job.id(),job.scopeType(),job.scopeId(),job.subjectId(),job.status(),job.authorityUntil());}
}
