package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

/** This store runs only inside the current original-request source fence; it never grants permission. */
final class JdbcNativeDemoPreparedCommands {
    record Held(UUID id,UUID commandId,String verb,Map<String,Object> input,boolean consumed,String result,Instant expiresAt) {}
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final Clock clock;private final ZoneId storedTimeZone;
    JdbcNativeDemoPreparedCommands(DataSource source,ObjectMapper mapper,Clock clock,ZoneId storedTimeZone){jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);this.mapper=NativeDemoCommandJson.preservingFields(mapper);this.clock=Objects.requireNonNull(clock);this.storedTimeZone=Objects.requireNonNull(storedTimeZone);}
    record PreparedInput(NativeDemoUsageConfirmation.Prepared receipt, Map<String,Object> input) {}
    PreparedInput prepare(NativeDemoUsageAuthority.Context context,NativeDemoUsageConfirmation.Intent intent,
            Function<Held,Map<String,Object>> canonical, Function<Map<String,Object>,Instant> planDeadline){
        request(context);var expected=intent.expected();if(!expected.expectedActorId().equals(Long.toString(context.actor))||!expected.expectedScopeType().equals(type(context))||!Objects.equals(expected.expectedScopeId(),context.tenant==null?null:context.tenant.toString()))throw denied();
        String scope=key(context);var budget=jdbc.queryForList("SELECT id FROM native_demo_usage_prepared_budget WHERE id=1 FOR UPDATE");if(budget.size()!=1)throw new IllegalStateException("Native preparation budget unavailable");var same=jdbc.queryForList("SELECT id,input_hash FROM native_demo_usage_prepared_command WHERE scope_key=? AND subject_id=? AND command_id=? FOR UPDATE",scope,context.actor,intent.commandId().toString());
        Held existing = null;
        if (same.isEmpty()) {
            Long receipt=jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_usage_command_receipt WHERE scope_key=? AND actor_id=? AND command_id=? FOR SHARE",Long.class,scope,context.actor,intent.commandId().toString());if(receipt==null||receipt!=0)throw denied();
            Long count=jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_usage_prepared_command WHERE subject_id=? AND status='READY' AND expires_at>? FOR SHARE",Long.class,context.actor,utc(clock.instant()));Long global=jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_usage_prepared_command WHERE status='READY' AND expires_at>? FOR SHARE",Long.class,utc(clock.instant()));if(count==null||global==null||count>=32||global>=1024)throw new IllegalStateException("Native demo preparation capacity exhausted");
        } else {
            existing = load(context, new NativeDemoUsageConfirmation.Commit(UUID.fromString(same.getFirst().get("id").toString()), intent.commandId()));
            if (!intent.verb().equals(existing.verb())) throw denied();
        }
        // Acquire preparation and receipt locks before resolving or locking the business target.
        var input = canonical.apply(existing);
        String document=json(input);if(document.getBytes(StandardCharsets.UTF_8).length>65536)throw new IllegalArgumentException("Prepared intent budget exceeded");String inputHash=digest(document);
        if (existing != null) {
            if (!inputHash.equals(same.getFirst().get("input_hash"))) throw denied();
            return new PreparedInput(response(context, existing, inputHash), input);
        }
        Instant fixedPlanUntil = planDeadline.apply(input);
        var original=VerifiedCredentialContext.current();Instant until=expiresAt(clock.instant(),original,context.grants,context.deadline);if(fixedPlanUntil!=null&&fixedPlanUntil.isBefore(until))until=fixedPlanUntil;context.guard(until);Instant retainUntil=Collections.max(List.of(original.authenticationUntil(),original.authorityUntil(),until));
        UUID id=UUID.randomUUID();Instant created=clock.instant();if(!created.isBefore(until))throw denied();
        jdbc.update("INSERT INTO native_demo_usage_prepared_command(id,subject_id,scope_type,scope_id,scope_key,command_id,verb,input_document,input_hash,source_hash,release_epoch,expires_at,retain_until,status,revision,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'READY',1,?)",id.toString(),context.actor,type(context),context.tenant,scope,intent.commandId().toString(),intent.verb(),document,inputHash,context.sourceHash(),context.release.epoch(),utc(until),utc(retainUntil),utc(created));
        return new PreparedInput(new NativeDemoUsageConfirmation.Prepared(id,intent.commandId(),intent.verb(),inputHash,context.sourceHash(),Long.toString(context.release.epoch()),until), input);
    }
    static Instant expiresAt(Instant now,VerifiedCredentialContext.Snapshot original,
            List<com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant> grants,Instant sourceDeadline){
        Instant until=now.plusSeconds(300);
        for(var limit:List.of(original.authenticationUntil(),original.authorityUntil(),sourceDeadline))if(limit.isBefore(until))until=limit;
        for(var grant:grants)if(grant.endsAt()!=null&&grant.endsAt().isBefore(until))until=grant.endsAt();
        if(!now.isBefore(until))throw denied();
        return until;
    }
    String verbHint(NativeDemoUsageConfirmation.Commit command){var original=VerifiedCredentialContext.current();if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw denied();String scope=original.scopeType().equals("PLATFORM")?"PLATFORM":"TENANT:"+original.scopeId();var rows=jdbc.queryForList("SELECT verb FROM native_demo_usage_prepared_command WHERE id=? AND command_id=? AND subject_id=? AND scope_key=?",String.class,command.previewId().toString(),command.commandId().toString(),original.subjectId(),scope);if(rows.size()!=1)throw denied();return rows.getFirst();}
    Held load(NativeDemoUsageAuthority.Context context,NativeDemoUsageConfirmation.Commit command){request(context);var rows=jdbc.queryForList("SELECT * FROM native_demo_usage_prepared_command WHERE id=? FOR UPDATE",command.previewId().toString());if(rows.size()!=1)throw denied();var row=rows.getFirst();Long scope=row.get("scope_id")==null?null:((Number)row.get("scope_id")).longValue();Instant until=databaseInstant(row.get("expires_at"));
        if(((Number)row.get("subject_id")).longValue()!=context.actor||!type(context).equals(row.get("scope_type"))||!Objects.equals(context.tenant,scope)||!key(context).equals(row.get("scope_key"))||!command.commandId().toString().equals(row.get("command_id"))||!context.sourceHash().equals(row.get("source_hash"))||context.release.epoch()!=((Number)row.get("release_epoch")).longValue())throw denied();context.guard(until);
        Map<String,Object> input;try{input=mapper.readValue(row.get("input_document").toString(),Map.class);}catch(Exception error){throw new IllegalStateException("Corrupt immutable native preparation",error);}if(!digest(json(input)).equals(row.get("input_hash")))throw denied();
        return new Held(command.previewId(),command.commandId(),row.get("verb").toString(),Collections.unmodifiableMap(input),"CONSUMED".equals(row.get("status")),row.get("result_document")==null?null:row.get("result_document").toString(),until);
    }
    record ResultHeld(Held prepared,String sourceHash) {}
    /** Current read of the exact original command, deliberately independent of its expired execution proof. */
    Optional<ResultHeld> resultHeld(NativeDemoUsageAuthority.Context context,String verb,UUID command){
        request(context);
        var records=jdbc.queryForList("SELECT * FROM native_demo_usage_prepared_command WHERE scope_key=? AND subject_id=? AND command_id=? FOR SHARE",key(context),context.actor,command.toString());
        if(records.isEmpty())return Optional.empty();
        if(records.size()!=1)throw denied();var row=records.getFirst();
        Long scope=row.get("scope_id")==null?null:((Number)row.get("scope_id")).longValue();
        if(!verb.equals(row.get("verb"))||!type(context).equals(row.get("scope_type"))||!Objects.equals(context.tenant,scope)
            ||!key(context).equals(row.get("scope_key"))||((Number)row.get("subject_id")).longValue()!=context.actor
            ||!command.toString().equals(row.get("command_id")))throw denied();
        String state=Objects.toString(row.get("status"),"");if(!Set.of("READY","CONSUMED").contains(state))throw denied();
        Map<String,Object> input;try{input=mapper.readValue(row.get("input_document").toString(),Map.class);}catch(Exception corrupt){throw denied();}
        if(!digest(json(input)).equals(row.get("input_hash"))||!verb.equals(input.get("verb")))throw denied();
        var held=new Held(UUID.fromString(row.get("id").toString()),command,verb,Collections.unmodifiableMap(input),state.equals("CONSUMED"),row.get("result_document")==null?null:row.get("result_document").toString(),databaseInstant(row.get("expires_at")));
        return Optional.of(new ResultHeld(held,Objects.toString(row.get("source_hash"),"")));
    }
    Optional<NativeDemoUsageConfirmation.Prepared> originalGenerationPreparation(Optional<ResultHeld> found,NativeDemoUsageConfirmation.GenerationPlan plan){
        if(found.isEmpty())return Optional.empty();var held=found.get().prepared();
        if(!plan.jobId().toString().equals(held.input().get("jobId"))||!plan.inputHash().equals(held.input().get("inputHash")))throw denied();
        var metadata=jdbc.queryForMap("SELECT input_hash,release_epoch,source_hash FROM native_demo_usage_prepared_command WHERE id=? FOR SHARE",held.id().toString());
        return Optional.of(new NativeDemoUsageConfirmation.Prepared(held.id(),held.commandId(),"generate",metadata.get("input_hash").toString(),metadata.get("source_hash").toString(),metadata.get("release_epoch").toString(),held.expiresAt(),plan));
    }
    boolean executionExpired(ResultHeld original){return !clock.instant().isBefore(original.prepared().expiresAt());}
    NativeDemoUsageConfirmation.Committed consumedResult(ResultHeld original){
        if(!original.prepared().consumed()||original.prepared().result()==null)throw denied();
        try{return mapper.readValue(original.prepared().result(),NativeDemoUsageConfirmation.Committed.class);}catch(Exception corrupt){throw denied();}
    }
    void consume(NativeDemoUsageAuthority.Context context,Held held,Object result){request(context);if(held.consumed())throw denied();context.guard(held.expiresAt());if(jdbc.update("UPDATE native_demo_usage_prepared_command SET status='CONSUMED',result_document=?,revision=revision+1 WHERE id=? AND status='READY'",json(result),held.id().toString())!=1)throw denied();}
    private NativeDemoUsageConfirmation.Prepared response(NativeDemoUsageAuthority.Context context,Held held,String inputHash){return new NativeDemoUsageConfirmation.Prepared(held.id(),held.commandId(),held.verb(),inputHash,context.sourceHash(),Long.toString(context.release.epoch()),held.expiresAt());}
    private void request(NativeDemoUsageAuthority.Context context){var original=VerifiedCredentialContext.current();if(context.delegatedFacts!=null||original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=context.actor||!type(context).equals(original.scopeType())||!Objects.equals(context.tenant,original.scopeId()))throw denied();}
    private String json(Object value){try{return mapper.writeValueAsString(canonical(value));}catch(Exception error){throw new IllegalArgumentException("Invalid bounded canonical intent",error);}}
    private Object canonical(Object value){if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();for(var item:map.entrySet()){if(!(item.getKey() instanceof String key))throw new IllegalArgumentException("Text intent keys required");sorted.put(key,canonical(item.getValue()));}return sorted;}if(value instanceof List<?> values)return values.stream().map(this::canonical).toList();if(value instanceof Number number){try{return new java.math.BigDecimal(number.toString()).stripTrailingZeros();}catch(NumberFormatException invalid){throw new IllegalArgumentException("Finite canonical number required");}}return value;}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception error){throw new IllegalStateException(error);}}
    private static String type(NativeDemoUsageAuthority.Context context){return context.platformScope?"PLATFORM":"TENANT";}private static String key(NativeDemoUsageAuthority.Context context){return context.platformScope?"PLATFORM":"TENANT:"+context.tenant;}
    private Instant databaseInstant(Object value){if(value instanceof LocalDateTime date)return date.atZone(storedTimeZone).toInstant();if(value instanceof java.sql.Timestamp timestamp)return timestamp.toLocalDateTime().atZone(storedTimeZone).toInstant();throw new IllegalStateException("Invalid persisted UTC expiry");}
    private LocalDateTime utc(Instant value){return LocalDateTime.ofInstant(value,storedTimeZone);}private static AccessDeniedException denied(){return new AccessDeniedException("Native command confirmation changed or expired");}
}
