package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Native row mutations own scope, CAS, source-bound receipts and all actual object decisions. */
public final class JdbcNativeDemoUsageRows implements DemoUsageApprovalWriteback {
    record SubmissionCoverage(String method, UUID delegationId, long expectedRows, long firstRowId, long lastRowId) {}
    public record Mutation(long actor,String scopeType,Long scopeId,String verb,UUID commandId,List<String> ids,String beforeHash,String afterHash,String inputHash,String sourceHash,UUID generationId,long leaseToken,long releaseEpoch,SubmissionCoverage submissionCoverage) {
        public Mutation(long actor,String scopeType,Long scopeId,String verb,UUID commandId,List<String> ids,String beforeHash,String afterHash,String inputHash,String sourceHash,UUID generationId,long leaseToken,long releaseEpoch) {
            this(actor,scopeType,scopeId,verb,commandId,ids,beforeHash,afterHash,inputHash,sourceHash,generationId,leaseToken,releaseEpoch,null);
        }
        public Mutation { ids=List.copyOf(ids); }
    }
    public record RowState(long id,long revision,Long tenant,NativeDemoUsageDefinition definition,String sourceHash,UUID generationId,Long leaseToken,
                           Status documentStatus,Long applicant){
        public RowState(long id,long revision,Long tenant,NativeDemoUsageDefinition definition,String sourceHash,
                        UUID generationId,Long leaseToken) {
            this(id,revision,tenant,definition,sourceHash,generationId,leaseToken,Status.OPEN,null);
        }
    }
    private record Prior(String verb,String inputHash,String sourceHash,String revision,List<String> ids,List<Map<String,Object>> results){}
    private static final Set<String> JSON_FIELDS=Set.of("metadata","tags","selectedFeatures","attachmentInfo");
    private static final List<String> FIELDS=NativeDemoUsageDefinition.fields().stream().sorted().toList();
    private static final Map<String, String> FIELD_COLUMNS = FIELDS.stream().collect(
        java.util.stream.Collectors.toUnmodifiableMap(field -> field, NativeDemoUsageDefinition::column));
    static final String SELECT="d.id,d.pbac_revision,d.tenant_id,d.generation_id,d.generation_lease_token,d.document_status,d.document_applicant_id,"+String.join(",",FIELDS.stream().map(f->"d."+FIELD_COLUMNS.get(f)).toList());
    // Keep d as a base-table locking target; scope facts match the final object PEP even for PLATFORM NULL storage.
    static final String QUERY_SOURCE="demo_export_usage d JOIN (SELECT id,COALESCE(CAST(tenant_id AS CHAR),'PLATFORM') AS tenant_key FROM demo_export_usage) owned_scope ON owned_scope.id=d.id";
    private static final String ACTIVE="d.deleted_at IS NULL";
    private static final String VISIBLE=ACTIVE+" AND (d.generation_id IS NULL OR EXISTS (SELECT 1 FROM native_demo_usage_generation g WHERE g.id=d.generation_id AND g.status='PUBLISHED'))";
    private final JdbcTemplate jdbc;private final NamedParameterJdbcTemplate named;private final ObjectMapper mapper;private final ObjectMapper commandMapper;private final NativeDemoUsageAuthority authority;private final Consumer<Mutation> mutationAudit;
    private final java.util.function.Supplier<DemoUsageApprovalWorkflow> documentWorkflows;
    public JdbcNativeDemoUsageRows(DataSource source,ObjectMapper mapper,NativeDemoUsageAuthority authority,Consumer<Mutation> mutationAudit) {
        this(source, mapper, authority, mutationAudit, () -> null);
    }
    JdbcNativeDemoUsageRows(DataSource source,ObjectMapper mapper,NativeDemoUsageAuthority authority,
                           Consumer<Mutation> mutationAudit,java.util.function.Supplier<DemoUsageApprovalWorkflow> documentWorkflows){this.jdbc=new JdbcTemplate(Objects.requireNonNull(source));this.jdbc.setQueryTimeout(10);this.named=new NamedParameterJdbcTemplate(jdbc);this.mapper=Objects.requireNonNull(mapper);this.commandMapper=NativeDemoCommandJson.preservingFields(mapper);this.authority=Objects.requireNonNull(authority);this.mutationAudit=Objects.requireNonNull(mutationAudit);this.documentWorkflows=Objects.requireNonNull(documentWorkflows);}

    public NativeDemoUsageCommands.Page list(Map<String,Object> filters,int page,int size){
        return listRows(filters,page,size,"read",true);
    }
    public NativeDemoUsageCommands.Page listForEdit(Map<String,Object> filters,int page,int size){
        return listRows(filters,page,size,"update",true);
    }
    /** Dedicated edit entry: use only after the HTTP resource is bound to the update action. */
    NativeDemoUsageCommands.Page editCandidates(Map<String,Object> filters,int page,int size){
        return listRows(filters,page,size,"update",false);
    }
    private NativeDemoUsageCommands.Page listRows(Map<String,Object> filters,int page,int size,String verb,boolean requireDatasetListing){
        Objects.requireNonNull(filters);if(page<0||size<1||size>100||page>100000)throw new IllegalArgumentException("Bounded native demo page required");
        if(!Set.of("productCode","status","documentStatus","startDate","endDate").containsAll(filters.keySet()))throw new IllegalArgumentException("Unknown native demo filters");
        return authority.execute(requireDatasetListing ? Set.of("list",verb) : Set.of(verb),context->{
            if(requireDatasetListing)context.decide("list","dataset",datasetFacts(context,0));
            var filterFields=new HashSet<String>();filters.forEach((key,value)->{if(value!=null&&!key.equals("documentStatus"))filterFields.add(key.equals("startDate")||key.equals("endDate")?"usageDate":key);});var plan=context.rowPlan(verb,columns(),filterFields);
            var values=new LinkedHashMap<String,Object>(plan.parameters());var predicate=new StringBuilder(scope(context)+" AND "+VISIBLE+" AND ("+plan.predicate()+")");
            if ("update".equals(verb)) {
                predicate.append(" AND (d.document_status='OPEN' OR (d.document_status='RETURNED' AND d.document_applicant_id=:editor))");
                values.put("editor",context.actor);
            }
            for(var item:filters.entrySet())if(item.getValue()!=null){String name=item.getKey();Object value=item.getValue();if(!(value instanceof String text)||text.isBlank())throw new IllegalArgumentException("Typed demo filter required");
                if(name.equals("documentStatus")){
                    values.put("documentStatus",Status.valueOf(text).name());
                    predicate.append(" AND d.document_status=:documentStatus");
                }
                else if(name.equals("startDate")||name.equals("endDate")){LocalDate date=LocalDate.parse(text);if(!date.toString().equals(text))throw new IllegalArgumentException("Canonical demo filter date required");values.put("filter_"+name,java.sql.Date.valueOf(date));predicate.append(" AND d.usage_date ").append(name.equals("startDate")?">=":"<=").append(" :filter_").append(name);}
                else{if(text.length()>(name.equals("productCode")?64:20))throw new IllegalArgumentException("Bounded demo filter required");values.put("filter_"+name,text);predicate.append(" AND d.").append(NativeDemoUsageDefinition.column(name)).append("=:filter_").append(name);}}
            if(!context.platformScope)values.put("ownedTenant",context.tenant);
            long total=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) FROM "+QUERY_SOURCE+" WHERE "+predicate,values,Long.class));
            values.put("ownedLimit",size);values.put("ownedOffset",Math.multiplyExact((long)page,size));
            var rows=named.query("SELECT "+SELECT+" FROM "+QUERY_SOURCE+" WHERE "+predicate+" ORDER BY d.id DESC LIMIT :ownedLimit OFFSET :ownedOffset",values,(rs,index)->readRow(rs));
            rows=lockPage(rows,predicate.toString(),values);
            var result=new ArrayList<NativeDemoUsageCommands.Row>();for(var row:rows){context.decide(verb,Long.toString(row.id()),facts(context,row,null));result.add(project(context,verb,row,List.of()));}
            context.guard(plan.validUntil());return new NativeDemoUsageCommands.Page(total,result);
        });
    }
    /** Count/candidates are one RR snapshot; only returned objects are current-read locked.
     * Generation precedes row locks, matching publication/cleanup. A changed page fails closed.
     */
    List<RowState> lockPage(List<RowState> candidates,String predicate,Map<String,Object> values){
        if(candidates.size()>100||candidates.stream().map(RowState::id).distinct().count()!=candidates.size())throw conflict();
        var generations=candidates.stream().map(RowState::generationId).filter(Objects::nonNull).distinct().sorted().toList();
        for(var generation:generations){
            var states=jdbc.queryForList("SELECT status FROM native_demo_usage_generation WHERE id=? FOR SHARE",String.class,generation.toString());
            if(!states.equals(List.of("PUBLISHED")))throw conflict();
        }
        var locked=new HashMap<Long,RowState>();
        for(var candidate:candidates.stream().sorted(Comparator.comparingLong(RowState::id)).toList()){
            var exact=new LinkedHashMap<String,Object>(values);exact.put("pageRowId",candidate.id());
            // FORCE INDEX makes the current lock a primary-key lookup, never an OFFSET/range scan.
            var rows=named.query("SELECT "+SELECT+" FROM "+QUERY_SOURCE.replace("demo_export_usage d JOIN","demo_export_usage d FORCE INDEX (PRIMARY) JOIN")+" WHERE d.id=:pageRowId AND ("+predicate+") FOR SHARE OF d",exact,(rs,index)->readRow(rs));
            if(rows.size()!=1||!Objects.equals(rows.getFirst().generationId(),candidate.generationId()))throw conflict();
            locked.put(candidate.id(),rows.getFirst());
        }
        return candidates.stream().map(row->locked.get(row.id())).toList();
    }
    public Optional<NativeDemoUsageCommands.Row> read(String id){return readAuthorized(id,"read");}
    /** Editing reads exactly the editable definition under the same object decision as saving. */
    public Optional<NativeDemoUsageCommands.Row> readForEdit(String id){return readAuthorized(id,"update");}
    private Optional<NativeDemoUsageCommands.Row> readAuthorized(String id,String verb){
        long target=positive(id);
        return authority.execute(Set.of(verb),context->{
            var row=lock(context,target,true);
            if(row.isEmpty())throw new AccessDeniedException("Current published owned demo row required");
            context.decide(verb,id,facts(context,row.get(),null));
            if ("update".equals(verb)) requireEditable(row.get(),context.actor);
            return Optional.of(project(context,verb,row.get(),verb.equals("read") ? history(row.get()) : List.of()));
        });
    }
    Optional<DemoUsageApprovalWorkflow.Diagram> approvalDiagram(
            String id, String instanceId, java.util.function.Supplier<DemoUsageApprovalWorkflow> workflow) {
        long target = positive(id);
        return authority.execute(Set.of("read"), context -> {
            var row = lock(context, target, true)
                    .orElseThrow(() -> new AccessDeniedException("Current published owned demo row required"));
            context.decide("read", id, facts(context, row, null));
            boolean bound = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM native_demo_usage_document_history
                      WHERE tenant_id <=> ? AND usage_id=? AND revision<=? AND transition IN ('OPEN_DOCUMENT','SUBMIT')
                        AND BINARY workflow_instance_id=BINARY ?)
                    """, Boolean.class, row.tenant(), row.id(), row.revision(), instanceId));
            if (!bound) return Optional.empty();
            var engine = workflow.get();
            return engine == null ? Optional.empty() : engine.diagram(row.tenant(), row.id(), instanceId);
        });
    }

    public NativeDemoUsageCommands.Receipt create(NativeDemoUsageCommands.Create command){return authority.execute(Set.of("create"),context->createHeld(context,command));}
    NativeDemoUsageCommands.Receipt createHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Create command){return createPreparedHeld(context,command,null);}
    NativeDemoUsageCommands.Receipt createPreparedHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Create command,Long reservedId){held(context);var definition=createDefinition(command.definition());String input=hash(Map.of("verb","create","definition",command.definition()));
        var prior=prior(context,command.commandId(),"create",input);if(prior!=null){for(var item:prior.results()){long target=positive(item.get("id").toString());var current=lock(context,target,true).orElseThrow(JdbcNativeDemoUsageRows::conflict);verifyFieldCreate(context,target,definition,command.definition().keySet(),current);}return replay(context,prior,command.commandId());}
        long id=reservedId==null?allocate(context,1):reservedId;if(id<1||lock(context,id,false).isPresent())throw conflict();var proposed=new RowState(id,1,context.tenant,definition,null,null,null);context.decide("create",Long.toString(id),facts(context,null,definition,id));
        verifyFieldCreate(context,id,definition,command.definition().keySet(),null);
        insert(context,id,definition,null,null);var actual=lock(context,id,true).orElseThrow();if(actual.revision()!=1||!actual.sourceHash().equals(definitionHash(definition)))throw conflict();context.decide("create",Long.toString(id),actualFacts(context,null,actual,definition));
        verifyFieldCreate(context,id,definition,command.definition().keySet(),actual);
        var workflow = documentWorkflows.get();
        if (workflow != null) workflow.open(context.tenant,id,context.actor)
                .ifPresent(opened -> recordWorkflowEvent(actual,context.actor,Transition.OPEN_DOCUMENT,null,opened.instanceId()));
        return persist(context,command.commandId(),"create",input,List.of(result(null,actual)),"1");
    }
    static NativeDemoUsageDefinition createDefinition(Map<String,Object> supplied){
        if(!FIELDS.containsAll(supplied.keySet()))throw new IllegalArgumentException("Unknown demo creation field");
        var complete=new LinkedHashMap<String,Object>();FIELDS.forEach(field->complete.put(field,null));complete.putAll(supplied);
        return new NativeDemoUsageDefinition(complete);
    }
    void verifyFieldCreate(NativeDemoUsageAuthority.Context context,long id,NativeDemoUsageDefinition proposed,Set<String> supplied,RowState actual){
        var phases=new ArrayList<Map<com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute,com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Value>>();
        phases.add(facts(context,null,proposed,id));if(actual!=null)phases.add(actualFacts(context,null,actual,proposed));
        var written=new HashSet<>(supplied);proposed.values().forEach((field,value)->{if(value!=null)written.add(field);});
        if(actual!=null)actual.definition().values().forEach((field,value)->{if(value!=null)written.add(field);});
        try{context.fields("create",phases).requireWritableFields(written);}
        catch(com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
    }
    public NativeDemoUsageCommands.Receipt update(NativeDemoUsageCommands.Update command){return authority.execute(Set.of("update"),context->updateHeld(context,command));}
    NativeDemoUsageCommands.Receipt updateHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Update command){held(context);long id=positive(command.id()),revision=positive(command.expectedRevision());
        if(!NativeDemoUsageDefinition.fields().containsAll(command.definition().keySet()))throw new IllegalArgumentException("Unknown demo field");
        String input=hash(Map.of("verb","update","id",command.id(),"revision",command.expectedRevision(),"definition",command.definition()));
        var prior=prior(context,command.commandId(),"update",input);if(prior!=null){var current=lock(context,id,true).orElseThrow(()->new AccessDeniedException("Current owned published demo row required"));verifySuppliedFields(context,current,command.definition());return replay(context,prior,command.commandId());}var before=lock(context,id,true).orElseThrow(()->new AccessDeniedException("Current owned published demo row required"));if(before.revision()!=revision)throw conflict();
        requireEditable(before,context.actor);
        verifySuppliedFields(context,before,command.definition());
        var definition=mergeDefinition(before,command.definition());
            context.decide("update",command.id(),facts(context,before,null));context.decide("update",command.id(),facts(context,before,definition));
            verifyFieldUpdate(context,before,definition);
            var parameters=new ArrayList<Object>();var assignments=new ArrayList<String>();for(String field:FIELDS){assignments.add(NativeDemoUsageDefinition.column(field)+"=?");parameters.add(sqlValue(field,definition.values().get(field)));}parameters.add(id);parameters.add(revision);
            if(jdbc.update("UPDATE demo_export_usage SET "+String.join(",",assignments)+",pbac_revision=pbac_revision+1 WHERE id=? AND pbac_revision=?",parameters.toArray())!=1)throw conflict();
            var actual=lock(context,id,true).orElseThrow();if(actual.revision()!=Math.addExact(revision,1)||!definitionHash(actual.definition()).equals(definitionHash(definition)))throw conflict();context.decide("update",command.id(),actualFacts(context,before,actual,definition));
            try{context.fields("update",List.of(facts(context,before,null),facts(context,before,definition),actualFacts(context,before,actual,definition))).mergeActual(before.definition().values(),actual.definition().values());}
            catch(com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
            return persist(context,command.commandId(),"update",input,List.of(result(before,actual)),Long.toString(actual.revision()));}
    void verifySuppliedFields(NativeDemoUsageAuthority.Context context,RowState before,Map<String,Object> supplied){
        if(!NativeDemoUsageDefinition.fields().containsAll(supplied.keySet()))throw new IllegalArgumentException("Unknown demo field");
        try{context.fields("update",List.of(facts(context,before,null))).requireSuppliedFields(supplied.keySet());}
        catch(com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
    }
    NativeDemoUsageDefinition mergeDefinition(RowState before,Map<String,Object> supplied){
        if(!NativeDemoUsageDefinition.fields().containsAll(supplied.keySet()))throw new IllegalArgumentException("Unknown demo field");
        var merged=new LinkedHashMap<String,Object>(serial(before.definition().values()));merged.putAll(supplied);return new NativeDemoUsageDefinition(merged);
    }
    void verifyFieldUpdate(NativeDemoUsageAuthority.Context context,RowState before,NativeDemoUsageDefinition proposed){
        try{context.fields("update",List.of(facts(context,before,null),facts(context,before,proposed))).mergeActual(before.definition().values(),proposed.values());}
        catch(com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
    }
    public NativeDemoUsageCommands.Receipt delete(NativeDemoUsageCommands.Delete command){return remove(command.commandId(),List.of(new NativeDemoUsageCommands.Target(command.id(),command.expectedRevision())),false);}
    public NativeDemoUsageCommands.Receipt bulkDelete(NativeDemoUsageCommands.BulkDelete command){return remove(command.commandId(),command.targets(),true);}
    private NativeDemoUsageCommands.Receipt remove(UUID command,List<NativeDemoUsageCommands.Target> targets,boolean clear){return authority.execute(clear?Set.of("clear","delete"):Set.of("delete"),context->removeHeld(context,command,targets,clear));}
    NativeDemoUsageCommands.Receipt removeHeld(NativeDemoUsageAuthority.Context context,UUID command,List<NativeDemoUsageCommands.Target> targets,boolean clear){held(context);String verb=clear?"bulk-delete":"delete";var sorted=targets.stream().sorted(Comparator.comparingLong(t->positive(t.id()))).toList();String input=hash(Map.of("verb",verb,"targets",sorted.stream().map(t->Map.of("id",t.id(),"revision",t.revision())).toList()));
        if(clear)context.decide("clear","dataset",datasetFacts(context,targets.size()));var prior=prior(context,command,verb,input);if(prior!=null)return replay(context,prior,command);
        var originals = new ArrayList<RowState>();
        for (var target : sorted) {
            originals.add(authorizeRemovalTarget(context, target, JdbcNativeDemoUsageRows::conflict));
        }
        var results = new ArrayList<Map<String, Object>>();
        for (var row : originals) {
            String instance = lifecycleInstance(row);
            if (instance != null) {
                var workflow = documentWorkflows.get();
                if (workflow == null) throw conflict();
                workflow.discard(row.tenant(), row.id(), context.actor, instance);
            }
            if (jdbc.update("""
                    UPDATE demo_export_usage
                    SET deleted_at=CURRENT_TIMESTAMP(6), pbac_revision=pbac_revision+1
                    WHERE id=? AND pbac_revision=? AND deleted_at IS NULL
                    """, row.id(), row.revision()) != 1) throw conflict();
            if (lock(context, row.id(), false).isPresent()) throw conflict();
            context.decide("delete", Long.toString(row.id()), absentFacts(context, row));
            results.add(result(row, null));
        }
        return persist(context,command,verb,input,results,clear?"1":Long.toString(Math.addExact(originals.getFirst().revision(),1)));}

    RowState authorizeRemovalTarget(NativeDemoUsageAuthority.Context context, NativeDemoUsageCommands.Target target,
                                    java.util.function.Supplier<? extends RuntimeException> revisionMismatch) {
        var row = lock(context, positive(target.id()), true)
                .orElseThrow(() -> new AccessDeniedException("Current owned published demo row required"));
        if (row.revision() != positive(target.revision())) throw revisionMismatch.get();
        if (row.documentStatus() != Status.OPEN) throw new AccessDeniedException("Only open demo documents may be deleted");
        context.decide("delete", target.id(), facts(context, row, null));
        context.decide("delete", target.id(), absentFacts(context, row));
        return row;
    }

    /** Allocated native IDs are never recycled, including deletion and generation cancellation. */
    public long allocate(NativeDemoUsageAuthority.Context context,int count){held(context);if(count<1||count>NativeDemoUsageCommands.Generate.MAX_TOTAL_ROWS)throw new IllegalArgumentException("Bounded native row allocation required");Long first=jdbc.queryForObject("SELECT next_id FROM native_demo_usage_id_sequence WHERE singleton=1 FOR UPDATE",Long.class);if(first==null||first<1)throw new IllegalStateException("Native row allocation state missing");long next=Math.addExact(first,count);if(jdbc.update("UPDATE native_demo_usage_id_sequence SET next_id=? WHERE singleton=1 AND next_id=?",next,first)!=1)throw conflict();return first;}
    /** Worker retains original GENERATE and CREATE claims and same lease; every physical row has its own CREATE PEP. */
    void insertGeneratedHeld(NativeDemoUsageAuthority.Context context, JdbcNativeDemoGenerationStore.State generation, long position) {
        held(context);
        if (context.delegatedFacts == null || context.originalSourceProof == null) {
            throw new AccessDeniedException("Verified original generation delegation required");
        }
        if (generation.actor() != context.actor || !Objects.equals(context.tenant, generation.scopeId())
                || !(context.platformScope ? "PLATFORM" : "TENANT").equals(generation.scope())
                || !"RUNNING".equals(generation.status()) || generation.epoch() < 1) {
            throw new AccessDeniedException("Current generation actor, scope or lease differs");
        }
        UUID generationId = generation.id();
        long leaseToken = generation.epoch();
        long id = generation.plan().rowId(position);
        var definition = generation.plan().definition(position);
        String generateAction = context.action("generate");
        if(context.grants.stream().noneMatch(g->g.action().equals(generateAction)))throw new AccessDeniedException("Original GENERATE source required");
        if(!generation.generateOnly()){
            String createAction = context.action("create");
            if(context.grants.stream().noneMatch(g->g.action().equals(createAction)))throw new AccessDeniedException("Original CREATE source required");
            context.decide("create",Long.toString(id),facts(context,null,definition,id));
            verifyFieldCreate(context,id,definition,definition.values().keySet(),null);
        }
        insert(context,id,definition,generationId,leaseToken);
        String expectedHash=definitionHash(definition);
        // Match the stored generation hash as part of the existing locked readback.
        var actual=lockRow(context,id,false,false,expectedHash).orElseThrow(JdbcNativeDemoUsageRows::conflict);
        if(!generationId.equals(actual.generationId())||actual.leaseToken()==null||actual.leaseToken()!=leaseToken
                ||actual.revision()!=1||!actual.sourceHash().equals(expectedHash))throw conflict();
        if(!generation.generateOnly()){
            context.decide("create",Long.toString(id),actualFacts(context,null,actual,definition));
            verifyFieldCreate(context,id,definition,definition.values().keySet(),actual);
        }
        mutationAudit.accept(new Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,
                "generate-row",generationId,List.of(Long.toString(id)),"ABSENT",actual.sourceHash(),
                expectedHash,context.sourceHash(),generationId,leaseToken,context.release.epoch()));
    }
    private void insert(NativeDemoUsageAuthority.Context context,long id,NativeDemoUsageDefinition definition,UUID generation,Long leaseToken){held(context);var columns=new ArrayList<String>(List.of("id","tenant_id","pbac_revision","generation_id","generation_lease_token","pbac_generation_hash"));var values=new ArrayList<Object>();values.add(id);values.add(context.tenant);values.add(1L);values.add(generation==null?null:generation.toString());values.add(leaseToken);values.add(generation==null?null:definitionHash(definition));for(String field:FIELDS){columns.add(NativeDemoUsageDefinition.column(field));values.add(sqlValue(field,definition.values().get(field)));}jdbc.update("INSERT INTO demo_export_usage("+String.join(",",columns)+") VALUES("+String.join(",",Collections.nCopies(values.size(),"?"))+")",values.toArray());}
    public Optional<RowState> lock(NativeDemoUsageAuthority.Context context, long id, boolean publishedOnly) {
        return lockRow(context, id, publishedOnly, false, null);
    }
    Optional<RowState> lockPublishedResult(NativeDemoUsageAuthority.Context context, long id) {
        return lockRow(context, id, true, true, null);
    }
    private Optional<RowState> lockRow(NativeDemoUsageAuthority.Context context, long id, boolean publishedOnly, boolean shared, String expectedGenerationHash) {
        held(context);
        return lockRow(context.tenant,id,publishedOnly,shared,expectedGenerationHash);
    }

    private Optional<RowState> lockRow(Long tenant, long id, boolean publishedOnly, boolean shared, String expectedGenerationHash) {
        if (id < 1) throw new IllegalArgumentException("Canonical native row ID required");
        var args = new ArrayList<Object>();
        args.add(id);
        if (tenant != null) args.add(tenant);
        if (expectedGenerationHash != null) args.add(expectedGenerationHash);
        var rows = jdbc.query("SELECT " + SELECT + " FROM demo_export_usage d WHERE d.id=? AND "
            + (tenant == null ? "d.tenant_id IS NULL" : "d.tenant_id=?")
            + " AND " + (publishedOnly ? VISIBLE : ACTIVE)
            + (expectedGenerationHash == null ? "" : " AND BINARY d.pbac_generation_hash=BINARY ?") + (shared ? " FOR SHARE" : " FOR UPDATE"),
            (rs, index) -> readRow(rs), args.toArray());
        if (rows.size() > 1) throw new IllegalStateException("Duplicate native row identity");
        return rows.stream().findFirst();
    }
    public Map<PolicyModel.Attribute,PolicyModel.Value> facts(NativeDemoUsageAuthority.Context context,RowState current,NativeDemoUsageDefinition proposed){if(current==null)throw new IllegalArgumentException("Absent facts require allocated ID");return facts(context,current,proposed,current.id());}
    Map<PolicyModel.Attribute,PolicyModel.Value> facts(NativeDemoUsageAuthority.Context context,RowState current,NativeDemoUsageDefinition proposed,long id){var result=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();put(result,"id",Long.toString(id));put(result,"tenantId",context.platformScope?"PLATFORM":context.tenant.toString());put(result,"revision",current==null?"0":Long.toString(current.revision()));put(result,"proposedRevision",proposed==null?(current==null?"0":Long.toString(current.revision())):Long.toString(current==null?1:Math.addExact(current.revision(),1)));put(result,"beforeHash",current==null?"ABSENT":current.sourceHash());put(result,"afterHash",proposed==null?(current==null?"ABSENT":current.sourceHash()):definitionHash(proposed));var definition=proposed!=null?proposed:current==null?null:current.definition();if(definition!=null){for(String name:List.of("departmentId","productCode","status"))if(definition.values().get(name)!=null)put(result,name,definition.values().get(name).toString());if(definition.values().get("billable") instanceof Boolean flag)result.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("billable"))),new PolicyModel.Flag(flag));}return result;}
    private Map<PolicyModel.Attribute,PolicyModel.Value> actualFacts(NativeDemoUsageAuthority.Context context,RowState before,RowState actual,NativeDemoUsageDefinition proposed){var result=new HashMap<>(facts(context,before,proposed,actual.id()));put(result,"revision",Long.toString(actual.revision()));put(result,"proposedRevision",Long.toString(actual.revision()));put(result,"afterHash",actual.sourceHash());return result;}
    Map<PolicyModel.Attribute,PolicyModel.Value> absentFacts(NativeDemoUsageAuthority.Context context,RowState before){var result=new HashMap<>(facts(context,before,null));put(result,"proposedRevision",Long.toString(Math.addExact(before.revision(),1)));put(result,"afterHash","ABSENT");return result;}
    Map<PolicyModel.Attribute,PolicyModel.Value> datasetFacts(NativeDemoUsageAuthority.Context context,int selected){var result=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();put(result,"id","dataset");put(result,"tenantId",context.platformScope?"PLATFORM":context.tenant.toString());result.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("selectedCount"))),new PolicyModel.IntegerValue(Integer.toString(selected)));return result;}
    private static void put(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String name,String value){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name))),new PolicyModel.Text(value));}
    private static Map<PolicyModel.Attribute,String> columns(){var result=new HashMap<PolicyModel.Attribute,String>();for(String name:List.of("id","tenantId","revision","departmentId","productCode","status","billable"))result.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name))),switch(name){case "revision"->"d.pbac_revision";case "id"->"d.id";case "tenantId"->"owned_scope.tenant_key";case "departmentId"->"d.department_id";case "billable"->"d.is_billable";default->"d."+NativeDemoUsageDefinition.column(name);});return result;}
    private static String scope(NativeDemoUsageAuthority.Context context){return context.platformScope?"d.tenant_id IS NULL":"d.tenant_id=:ownedTenant";}
    private static String scopeKey(NativeDemoUsageAuthority.Context context){return context.platformScope?"PLATFORM":"TENANT:"+context.tenant;}
    private static void held(NativeDemoUsageAuthority.Context context){Objects.requireNonNull(context);if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()==null||TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()!=Connection.TRANSACTION_REPEATABLE_READ)throw new IllegalStateException("Owned RR native row transaction required");}
    RowState readRow(ResultSet rs)throws SQLException{long id=rs.getLong("id"),revision=rs.getLong("pbac_revision");long tenant=rs.getLong("tenant_id");Long exact=rs.wasNull()?null:tenant;String generation=rs.getString("generation_id");long lease=rs.getLong("generation_lease_token");Long epoch=rs.wasNull()?null:lease;var values=new LinkedHashMap<String,Object>();for(String field:FIELDS){Object value=rs.getObject(FIELD_COLUMNS.get(field));if(value instanceof java.sql.Date date)value=date.toLocalDate().toString();else if(value instanceof java.sql.Time time)value=time.toLocalTime().toString();else if(field.equals("billable")&&value instanceof Number number)value=number.intValue()!=0;else if(field.equals("departmentId")&&value!=null)value=value.toString();else if(field.equals("qualityScore")&&value instanceof Number number)value=number.intValue();else if(JSON_FIELDS.contains(field)&&value!=null)value=mapper.readValue(value.toString(),Object.class);values.put(field,value);}var definition=new NativeDemoUsageDefinition(values);return new RowState(id,revision,exact,definition,definitionHash(definition),generation==null?null:UUID.fromString(generation),epoch,
        Status.valueOf(rs.getString("document_status")),rs.getObject("document_applicant_id",Long.class));}
    private NativeDemoUsageCommands.Row project(NativeDemoUsageAuthority.Context context,String verb,RowState state,
                                                 List<DemoUsageDocument.Event> history){
        var fields=context.fields(verb,List.of(facts(context,state,null)));
        return new NativeDemoUsageCommands.Row(Long.toString(state.id()),Long.toString(state.revision()),
                fields.project(serial(state.definition().values())),
                new NativeDemoUsageCommands.FieldView(fields.readable(),fields.writable()),
                state.documentStatus(),documentTransitions(state, context.actor).stream()
                        .filter(JdbcNativeDemoUsageRows::applicantCommand).toList(),history);
    }

    private List<Transition> documentTransitions(RowState row, long actor) {
        var transitions = row.documentStatus().transitions(row.applicant(), actor);
        if (row.documentStatus() != Status.RETURNED || !transitions.contains(Transition.SUBMIT)) {
            return transitions;
        }
        var workflow = documentWorkflows.get();
        String instance = workflow == null ? null : lifecycleInstance(row);
        return instance != null && workflow.canWithdrawReturned(row.tenant(), row.id(), instance)
                ? List.of(Transition.SUBMIT, Transition.WITHDRAW) : transitions;
    }

    static void requireEditable(RowState row, long actor) {
        if (!row.documentStatus().editable()
                || row.documentStatus() == Status.RETURNED && !Objects.equals(row.applicant(), actor)) {
            throw new AccessDeniedException("Current demo document cannot be edited by this subject");
        }
    }

    private static boolean applicantCommand(Transition transition) {
        return transition == Transition.SUBMIT || transition == Transition.WITHDRAW;
    }

    RowState authorizeTransition(NativeDemoUsageAuthority.Context context, String id, String revision, Transition transition) {
        if (!applicantCommand(transition)) throw new AccessDeniedException("Review must use the workflow task");
        var row = lock(context, positive(id), true)
                .orElseThrow(() -> new AccessDeniedException("Current owned published demo row required"));
        context.decide("update",id,facts(context,row,null));
        if (row.revision() != positive(revision)
                || !documentTransitions(row, context.actor).contains(transition)) {
            throw new AccessDeniedException("Current revision, state or applicant does not allow this transition");
        }
        context.decide("update",id,facts(context,row,row.definition()));
        return row;
    }

    NativeDemoUsageCommands.Receipt transitionHeld(NativeDemoUsageAuthority.Context context, UUID command,
                                                    String id, String revision, Transition transition, String reason,
                                                    DemoUsageApprovalWorkflow workflow) {
        held(context);
        String input = hash(Map.of("id",id,"revision",revision,"transition",transition.name(),
                "reason",Objects.toString(reason,"")));
        var original = prior(context,command,"update",input);
        if (original != null) return replay(context,original,command);
        var before = authorizeTransition(context,id,revision,transition);
        String currentInstance = transition == Transition.SUBMIT || before.documentStatus() == Status.RETURNED
                ? lifecycleInstance(before) : approvalInstance(before);
        var outcome = workflow.advance(new DemoUsageApprovalWorkflow.Command(context.tenant, before.id(),
                context.actor, currentInstance, transition, reason, (String) before.definition().values().get("productName")));
        if (outcome.status() != transition.destination()
                || currentInstance != null && !currentInstance.equals(outcome.instanceId())) throw conflict();
        Long applicant = switch (transition) {
            case SUBMIT -> context.actor;
            case WITHDRAW -> null;
            case APPROVE, RETURN, OPEN_DOCUMENT -> before.applicant();
        };
        int changed = jdbc.update("""
                UPDATE demo_export_usage
                SET document_status=?, document_applicant_id=?, pbac_revision=pbac_revision+1
                WHERE tenant_id <=> ? AND id=? AND pbac_revision=? AND deleted_at IS NULL
                """, outcome.status().name(),applicant,context.tenant,before.id(),before.revision());
        if (changed != 1) throw conflict();
        var actual = lock(context,before.id(),true).orElseThrow(JdbcNativeDemoUsageRows::conflict);
        if (actual.revision() != Math.addExact(before.revision(),1)
                || actual.documentStatus() != outcome.status()
                || !Objects.equals(actual.applicant(),applicant)
                || !actual.sourceHash().equals(before.sourceHash())) throw conflict();
        context.decide("update",id,actualFacts(context,before,actual,before.definition()));
        if (transition == Transition.SUBMIT && currentInstance == null && outcome.lifecycle()) {
            // Bulk-generated and pre-existing documents initialize their lifecycle on first submission.
            recordWorkflowEvent(before,context.actor,Transition.OPEN_DOCUMENT,null,outcome.instanceId());
        }
        recordWorkflowEvent(actual,context.actor,transition,reason,outcome.instanceId());
        return persist(context,command,"update",input,List.of(result(before,actual)),Long.toString(actual.revision()));
    }

    /** Called by the exact native task listener after the existing task authorization check. */
    @Override
    public void requireWorkflowReviewer(Long tenant, long id, long actor, String instance) {
        reviewTarget(tenant,id,actor,instance);
    }

    @Override
    public void applyWorkflowDecision(Long tenant, long id, long actor, String instance, Transition decision, String reason) {
        if (decision != Transition.APPROVE && decision != Transition.RETURN) {
            throw new AccessDeniedException("Approval end requires an authorized review decision");
        }
        var before = reviewTarget(tenant,id,actor,instance);
        if (jdbc.update("""
                UPDATE demo_export_usage SET document_status=?,pbac_revision=pbac_revision+1
                WHERE tenant_id <=> ? AND id=? AND pbac_revision=? AND document_status='PENDING_REVIEW'
                """,decision.destination().name(),tenant,id,before.revision()) != 1) throw conflict();
        var actual = lockRow(tenant,id,true,false,null).orElseThrow(JdbcNativeDemoUsageRows::conflict);
        if (actual.revision() != Math.addExact(before.revision(),1) || actual.documentStatus() != decision.destination()
                || !Objects.equals(actual.applicant(),before.applicant())
                || !actual.sourceHash().equals(before.sourceHash())) throw conflict();
        recordWorkflowEvent(actual,actor,decision,decision.validateReason(reason),instance);
    }

    private RowState reviewTarget(Long tenant, long id, long actor, String instance) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_REPEATABLE_READ)) {
            throw new IllegalStateException("Owned workflow transaction required");
        }
        var row = lockRow(tenant,id,true,false,null).orElseThrow(JdbcNativeDemoUsageRows::conflict);
        if (row.documentStatus() != Status.PENDING_REVIEW || row.applicant() == null
                || Objects.equals(row.applicant(),actor) || !approvalInstance(row).equals(instance)) {
            throw new AccessDeniedException("Pending document and independent reviewer required");
        }
        return row;
    }

    private void recordWorkflowEvent(RowState row, long actor, Transition transition, String reason, String instance) {
        jdbc.update("""
                INSERT INTO native_demo_usage_document_history(tenant_id,usage_id,revision,actor_id,transition,occurred_at,reason,workflow_instance_id)
                VALUES(?,?,?,?,?,CURRENT_TIMESTAMP(6),?,?)
                """,row.tenant(),row.id(),row.revision(),actor,transition.name(),reason,instance);
    }

    private String lifecycleInstance(RowState row) {
        var instances = jdbc.query("""
                SELECT workflow_instance_id FROM native_demo_usage_document_history
                WHERE tenant_id <=> ? AND usage_id=? AND revision<=? AND transition='OPEN_DOCUMENT'
                FOR SHARE
                """, (rs,index) -> rs.getString(1), row.tenant(), row.id(), row.revision());
        if (instances.size() > 1 || instances.size() == 1 && instances.getFirst() == null) throw conflict();
        return instances.isEmpty() ? null : instances.getFirst();
    }

    private String approvalInstance(RowState row) {
        var instances = jdbc.query("""
                SELECT workflow_instance_id FROM native_demo_usage_document_history
                WHERE tenant_id <=> ? AND usage_id=? AND revision=? AND transition='SUBMIT'
                FOR SHARE
                """,(rs,index)->rs.getString(1),row.tenant(),row.id(),row.revision());
        if (instances.size() != 1 || instances.getFirst() == null) {
            throw new AccessDeniedException("The current document revision requires a bound approval task");
        }
        return instances.getFirst();
    }

    private List<DemoUsageDocument.Event> history(RowState row) {
        return jdbc.query("""
                SELECT h.transition,h.actor_id,h.occurred_at,h.reason,h.workflow_instance_id,p.display_name
                FROM native_demo_usage_document_history h
                LEFT JOIN user_scope_profile p ON p.user_id=h.actor_id AND p.scope_key=?
                WHERE h.tenant_id <=> ? AND h.usage_id=? AND h.revision<=? ORDER BY h.revision DESC
                """,(rs,index)->new DemoUsageDocument.Event(Transition.valueOf(rs.getString("transition")),
                Long.toString(rs.getLong("actor_id")),rs.getObject("occurred_at",LocalDateTime.class),
                rs.getString("reason"),rs.getString("workflow_instance_id"),rs.getString("display_name")),
                row.tenant() == null ? "PLATFORM" : "TENANT:" + row.tenant(),row.tenant(),row.id(),row.revision());
    }
    private Object sqlValue(String field,Object value){if(value==null)return null;if(JSON_FIELDS.contains(field))return mapper.writeValueAsString(value);if(value instanceof LocalDate date)return java.sql.Date.valueOf(date);if(value instanceof LocalTime time)return java.sql.Time.valueOf(time);if(field.equals("departmentId"))return Long.parseLong(value.toString());return value;}
    private static long positive(String value){if(value==null||!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical positive string required");return Long.parseLong(value);}
    private static IllegalStateException conflict(){return new IllegalStateException("Current native demo revision or result changed");}
    String definitionHash(NativeDemoUsageDefinition definition){return hash(definition.values());}
    private String hash(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(canonical(value)).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}}
    static Map<String,Object> serial(Map<String,Object> source){var result=new TreeMap<String,Object>();source.forEach((key,value)->result.put(key,canonical(value)));return Collections.unmodifiableMap(result);}
    private static Object canonical(Object value){if(value==null||value instanceof Boolean||value instanceof String)return value;if(value instanceof BigDecimal decimal)return decimal.stripTrailingZeros();if(value instanceof Number number)return new BigDecimal(number.toString()).stripTrailingZeros();if(value instanceof LocalDate||value instanceof LocalTime)return value.toString();if(value instanceof List<?> list)return list.stream().map(JdbcNativeDemoUsageRows::canonical).toList();if(value instanceof Map<?,?> map){var result=new TreeMap<String,Object>();map.forEach((key,item)->result.put(key.toString(),canonical(item)));return result;}throw new IllegalArgumentException("Native canonical value required");}
    private Map<String,Object> result(RowState before,RowState after){var row=before!=null?before:after;var value=new LinkedHashMap<String,Object>();value.put("id",Long.toString(row.id()));value.put("beforeRevision",before==null?"0":Long.toString(before.revision()));value.put("afterRevision",after==null?Long.toString(Math.addExact(row.revision(),1)):Long.toString(after.revision()));value.put("before",before==null?null:serial(before.definition().values()));value.put("after",after==null?null:serial(after.definition().values()));value.put("beforeHash",before==null?"ABSENT":before.sourceHash());value.put("afterHash",after==null?"ABSENT":after.sourceHash());return value;}
    /** Receipt lookup follows the locked preparation; no snapshot read or mutation fallback is allowed. */
    Optional<NativeDemoUsageCommands.Receipt> commandResultHeld(NativeDemoUsageAuthority.Context context,UUID command,String verb,String originalSourceHash){
        held(context);
        var records=jdbc.queryForList("SELECT verb,source_hash,result_revision,affected_ids,result_document FROM native_demo_usage_command_receipt WHERE scope_key=? AND actor_id=? AND command_id=? FOR SHARE",scopeKey(context),context.actor,command.toString());
        if(records.isEmpty())return Optional.empty();if(records.size()!=1)throw conflict();var record=records.getFirst();
        if(!verb.equals(record.get("verb"))||!originalSourceHash.equals(record.get("source_hash")))throw conflict();
        String revision=Objects.toString(record.get("result_revision"),"");positive(revision);
        var ids=commandMapper.readValue(record.get("affected_ids").toString(),List.class);
        var results=commandMapper.readValue(record.get("result_document").toString(),List.class);
        if(ids.size()!=1||!(ids.getFirst() instanceof String id)||results.size()!=1||!(results.getFirst() instanceof Map<?,?> result)
            ||!id.equals(result.get("id"))||!revision.equals(result.get("afterRevision"))||!(result.get("after") instanceof Map<?,?>))throw conflict();
        positive(id);
        return Optional.of(new NativeDemoUsageCommands.Receipt(command.toString(),revision,List.of(id)));
    }
    private Prior prior(NativeDemoUsageAuthority.Context context,UUID command,String verb,String input){held(context);var rows=jdbc.queryForList("SELECT verb,input_hash,source_hash,result_revision,affected_ids,result_document FROM native_demo_usage_command_receipt WHERE scope_key=? AND actor_id=? AND command_id=? FOR UPDATE",scopeKey(context),context.actor,command.toString());if(rows.isEmpty())return null;if(rows.size()!=1)throw conflict();var row=rows.getFirst();if(!verb.equals(row.get("verb"))||!input.equals(row.get("input_hash"))||!context.sourceHash().equals(row.get("source_hash")))throw conflict();var ids=mapper.readValue(row.get("affected_ids").toString(),List.class);var results=mapper.readValue(row.get("result_document").toString(),List.class);return new Prior(verb,input,row.get("source_hash").toString(),row.get("result_revision").toString(),List.copyOf(ids),List.copyOf(results));}
    private NativeDemoUsageCommands.Receipt replay(NativeDemoUsageAuthority.Context context,Prior prior,UUID command){for(var item:prior.results()){long id=positive(item.get("id").toString());Object after=item.get("after");var current=lock(context,id,false);if(after==null){if(current.isPresent())throw conflict();var definition=new NativeDemoUsageDefinition((Map<String,Object>)item.get("before"));var before=new RowState(id,positive(item.get("beforeRevision").toString()),context.tenant,definition,item.get("beforeHash").toString(),null,null);context.decide("delete",Long.toString(id),facts(context,before,null));context.decide("delete",Long.toString(id),absentFacts(context,before));}else{var actual=current.orElseThrow(JdbcNativeDemoUsageRows::conflict);if(actual.revision()!=positive(item.get("afterRevision").toString())||!actual.sourceHash().equals(item.get("afterHash")))throw conflict();String verb=prior.verb();var proposed=new NativeDemoUsageDefinition((Map<String,Object>)after);RowState before=null;if(item.get("before") instanceof Map<?,?> original){before=new RowState(id,positive(item.get("beforeRevision").toString()),context.tenant,new NativeDemoUsageDefinition((Map<String,Object>)original),item.get("beforeHash").toString(),null,null);context.decide(verb,Long.toString(id),facts(context,before,null));}context.decide(verb,Long.toString(id),facts(context,before,proposed,id));context.decide(verb,Long.toString(id),actualFacts(context,before,actual,proposed));if(verb.equals("update")){if(before==null)throw conflict();verifyFieldUpdate(context,before,proposed);}}}
        return new NativeDemoUsageCommands.Receipt(command.toString(),prior.revision(),prior.ids());}
    private NativeDemoUsageCommands.Receipt persist(NativeDemoUsageAuthority.Context context,UUID command,String verb,String input,List<Map<String,Object>> results,String revision){var ids=results.stream().map(row->row.get("id").toString()).toList();jdbc.update("INSERT INTO native_demo_usage_command_receipt(scope_key,actor_id,command_id,verb,input_hash,source_hash,result_revision,affected_ids,result_document,created_at) VALUES(?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(6))",scopeKey(context),context.actor,command.toString(),verb,input,context.sourceHash(),revision,commandMapper.writeValueAsString(ids),commandMapper.writeValueAsString(results));mutationAudit.accept(new Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,verb,command,ids,hash(results.stream().map(r->r.get("beforeHash")).toList()),hash(results.stream().map(r->r.get("afterHash")).toList()),input,context.sourceHash(),null,0,context.release.epoch()));return new NativeDemoUsageCommands.Receipt(command.toString(),revision,ids);}
}
