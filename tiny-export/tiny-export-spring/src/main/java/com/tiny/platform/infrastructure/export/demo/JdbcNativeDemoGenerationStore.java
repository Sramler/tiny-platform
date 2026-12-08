package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Internal persistent state. Every caller must hold actual user/source/workload and physical lease authority. */
final class JdbcNativeDemoGenerationStore {
    record State(UUID id,UUID command,long actor,String scope,Long scopeId,String inputHash,String definitionHash,
            NativeDemoGenerationPlan plan,long staged,String status,long revision,UUID delegation,Instant authorityUntil,
            UUID owner,long epoch,Instant leaseUntil){
        boolean generateOnly() {
            return "PLATFORM".equals(scope) && scopeId == null && plan.usesServerProductCode()
                    && NativeDemoGenerationPlan.GENERATE_ONLY_DEFINITION_HASH.equals(definitionHash);
        }
        boolean knownDefinition() { return generateOnly() || NativeDemoGenerationPlan.definitionHash().equals(definitionHash); }
        Set<String> authorizationVerbs() { return generateOnly() ? Set.of("generate") : Set.of("generate","create"); }
        NativeDemoUsageCommands.GenerationSubmitted receipt(){return new NativeDemoUsageCommands.GenerationSubmitted(id,Long.toString(revision),status,plan.expectedRows(),staged,authorityUntil);}
    }
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final Clock clock;private final ZoneId zone;
    JdbcNativeDemoGenerationStore(DataSource source,ObjectMapper mapper,Clock clock,ZoneId zone){this.jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(10);this.mapper=Objects.requireNonNull(mapper);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);}
    State routingHint(UUID id){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Worker routing read must precede owned source transaction");return optional("SELECT * FROM native_demo_usage_generation WHERE id=?",id.toString()).orElseThrow(()->new IllegalArgumentException("Native generation does not exist"));}
    Optional<Boolean> generationModeHint(long actor, UUID command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Generation mode hint must precede source locks");
        var values = jdbc.queryForList("SELECT definition_hash FROM native_demo_usage_generation WHERE command_id=? AND subject_id=? AND scope_key='PLATFORM'",
                String.class, command.toString(), actor);
        return values.stream().findFirst().map(NativeDemoGenerationPlan.GENERATE_ONLY_DEFINITION_HASH::equals);
    }
    Optional<State> byCommand(UUID command){held();return optional("SELECT * FROM native_demo_usage_generation WHERE command_id=? FOR UPDATE",command.toString());}
    State lock(UUID id){held();return optional("SELECT * FROM native_demo_usage_generation WHERE id=? FOR UPDATE",id.toString()).orElseThrow(()->new IllegalArgumentException("Native generation does not exist"));}
    /** Called only after the source fence and exact generation row lock, in the phase transaction. */
    void requireDispatchReadyHeld(State state){
        requirePhaseReadyHeld(state,false);
    }
    void requireCleanupReadyHeld(State state){
        requirePhaseReadyHeld(state,true);
    }
    private void requirePhaseReadyHeld(State state,boolean cleanup){
        held();
        String sql="SELECT id FROM native_demo_usage_generation WHERE id=? AND revision=? AND dispatch_state IN ('READY','RETRY') AND (dispatch_next_at IS NULL OR dispatch_next_at<=?) FOR UPDATE";
        if(cleanup)sql=sql.replace("dispatch_","cleanup_");
        var eligible=jdbc.queryForList(sql,String.class,state.id().toString(),state.revision(),civil(clock.instant()));
        if(eligible.size()!=1)throw new IllegalStateException("Current generation dispatch is blocked or not due");
    }
    NativeDemoUsageCommands.GenerationSubmitted diagnosticReceipt(State state){
        held();var diagnostic=jdbc.queryForMap("SELECT dispatch_state,dispatch_revision,dispatch_reason,dispatch_next_at,cleanup_state,cleanup_revision,cleanup_reason,cleanup_next_at FROM native_demo_usage_generation WHERE id=? AND revision=? FOR SHARE",state.id().toString(),state.revision());
        String dispatch=Objects.toString(diagnostic.get("dispatch_state"));
        String dispatchReason = Objects.toString(diagnostic.get("dispatch_reason"), null);
        boolean originalDelegationRejected = dispatchReason != null && dispatchReason.startsWith("ORIGINAL_DELEGATION_");
        boolean eligible=!originalDelegationRejected&&"BLOCKED".equals(dispatch)&&"PENDING".equals(state.status())&&state.owner()==null&&state.epoch()==0&&state.delegation()!=null&&state.authorityUntil()!=null&&clock.instant().isBefore(state.authorityUntil());
        Long remaining=Set.of("FAILED","EXPIRED").contains(state.status())?jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=? FOR SHARE",Long.class,state.id().toString()):null;
        return new NativeDemoUsageCommands.GenerationSubmitted(state.id(),Long.toString(state.revision()),state.status(),state.plan().expectedRows(),state.staged(),state.authorityUntil(),dispatch,diagnostic.get("dispatch_revision").toString(),dispatchReason,instant(diagnostic.get("dispatch_next_at")),eligible,Objects.toString(diagnostic.get("cleanup_state")),diagnostic.get("cleanup_revision").toString(),Objects.toString(diagnostic.get("cleanup_reason"),null),instant(diagnostic.get("cleanup_next_at")),remaining);
    }
    void preparing(UUID id,NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,NativeDemoGenerationPlan plan,String definitionHash){
        preparing(id,context,command,plan,definitionHash,null);
    }
    void preparing(UUID id,NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,NativeDemoGenerationPlan plan,String definitionHash,Instant reservationUntil){
        held();var document=new TreeMap<String,Object>();document.put("commandId",command.commandId().toString());document.put("firstDate",command.firstDate().toString());document.put("days",command.days());document.put("rowsPerDay",command.rowsPerDay());document.put("productCode",command.productCode());
        if (command.targetRows() > 0) document.put("targetRows", command.targetRows());
        if (command.clearExisting()) document.put("clearExisting", true);
        int changed=jdbc.update("INSERT INTO native_demo_usage_generation(id,command_id,subject_id,scope_type,scope_id,scope_key,input_document,input_hash,definition_hash,expected_rows,first_row_id,last_row_id,status,created_at,reservation_expires_at,reservation_source_hash,reservation_release_epoch) VALUES(?,?,?,?,?,?,CAST(? AS JSON),?,?,?,?,?,'PREPARING',?,?,?,?)",id.toString(),command.commandId().toString(),context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,context.platformScope?"PLATFORM":"TENANT:"+context.tenant,mapper.writeValueAsString(document),plan.inputHash(),definitionHash,plan.expectedRows(),plan.rowId(0),plan.lastId(),civil(clock.instant()),reservationUntil==null?null:civil(reservationUntil),reservationUntil==null?null:context.sourceHash(),reservationUntil==null?null:context.release.epoch());exact(changed);
    }
    record Reservation(Instant expiresAt,String sourceHash,long releaseEpoch) {}
    Instant now(){return clock.instant();}
    Optional<Reservation> reservation(State state){held();var values=jdbc.queryForMap("SELECT reservation_expires_at,reservation_source_hash,reservation_release_epoch FROM native_demo_usage_generation WHERE id=? FOR UPDATE",state.id().toString());
        if(values.get("reservation_expires_at")==null){if(values.get("reservation_source_hash")!=null||values.get("reservation_release_epoch")!=null)throw new IllegalStateException("Incomplete reservation provenance");return Optional.empty();}
        Object until=values.get("reservation_expires_at");Instant expires=until instanceof LocalDateTime date?instant(date):instant(((java.sql.Timestamp)until).toLocalDateTime());
        return Optional.of(new Reservation(expires,Objects.toString(values.get("reservation_source_hash")),((Number)values.get("reservation_release_epoch")).longValue()));
    }
    void requireNoPreview(NativeDemoUsageAuthority.Context context, UUID command) {
        held();
        if (jdbc.queryForList("SELECT id FROM native_demo_usage_prepared_budget WHERE id=1 FOR UPDATE").size() != 1)
            throw new IllegalStateException("Generation reservation budget unavailable");
        String scopeKey = context.platformScope ? "PLATFORM" : "TENANT:" + context.tenant;
        if (!jdbc.queryForList("SELECT id FROM native_demo_usage_prepared_command WHERE scope_key=? AND subject_id=? AND command_id=? FOR UPDATE",
                scopeKey, context.actor, command.toString()).isEmpty())
            throw new org.springframework.security.access.AccessDeniedException("Existing generation preview cannot become a reservation or be refreshed");
    }
    void reserveCapacity(long actor) {
        held();
        // The caller holds the singleton preparation budget. Use a current read because
        // the authorization fence may already have established an older RR snapshot.
        var subjects = jdbc.queryForList("""
            SELECT subject_id FROM native_demo_usage_generation FORCE INDEX (idx_native_demo_reservation_expiry)
            WHERE status='PREPARING' AND reservation_expires_at>?
            ORDER BY reservation_expires_at,id LIMIT 1024 FOR SHARE
            """, Long.class, civil(clock.instant()));
        if (subjects.size() == 1024 || subjects.stream().filter(subject -> subject == actor).count() >= 32) {
            throw new IllegalStateException("Generation reservation capacity exhausted");
        }
    }
    void cancelReservation(State state){held();
        if(state.delegation()!=null||state.staged()!=0||state.owner()!=null||state.epoch()!=0||!"PREPARING".equals(state.status()))throw new org.springframework.security.access.AccessDeniedException("Only an unsubmitted empty reservation can be cancelled");
        Long rows=jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Long.class,state.id().toString());if(rows==null||rows!=0)throw new IllegalStateException("Reservation has physical rows");
        exact(jdbc.update("UPDATE native_demo_usage_generation SET status='CANCELLED',revision=revision+1 WHERE id=? AND revision=? AND status='PREPARING' AND delegation_id IS NULL AND staged_rows=0 AND lease_token=0 AND lease_owner IS NULL",state.id().toString(),state.revision()));
    }
    void enqueue(UUID id,UUID delegation,Instant until){held();if(!clock.instant().isBefore(until))throw new IllegalStateException("Original generation authority expired");exact(jdbc.update("UPDATE native_demo_usage_generation SET status='PENDING',delegation_id=?,authority_until=?,revision=revision+1 WHERE id=? AND status='PREPARING' AND delegation_id IS NULL",delegation.toString(),civil(until),id.toString()));}
    State claim(UUID id,UUID owner){held();var current=lock(id);requireDispatchReadyHeld(current);if(current.delegation()==null||current.authorityUntil()==null||!clock.instant().isBefore(current.authorityUntil()))throw new IllegalStateException("Original generation proof expired");if(!current.status().equals("PENDING")&&!(current.status().equals("RUNNING")&&current.leaseUntil()!=null&&!clock.instant().isBefore(current.leaseUntil())))throw new IllegalStateException("Generation not claimable");
        if(current.staged()!=0)throw new IllegalStateException("Staged old physical epoch must be independently cleaned before reclaim");
        long epoch=Math.addExact(current.epoch(),1);exact(jdbc.update("UPDATE native_demo_usage_generation SET status='RUNNING',lease_owner=?,lease_token=?,lease_until=?,revision=revision+1 WHERE id=? AND revision=?",owner.toString(),epoch,civil(min(clock.instant().plusSeconds(30),current.authorityUntil())),id.toString(),current.revision()));return lock(id);
    }
    State requireLease(UUID id,UUID owner,long epoch){var state=lock(id);requireDispatchReadyHeld(state);if(!state.status().equals("RUNNING")||!Objects.equals(state.owner(),owner)||state.epoch()!=epoch||state.authorityUntil()==null||state.leaseUntil()==null||!clock.instant().isBefore(state.authorityUntil())||!clock.instant().isBefore(state.leaseUntil()))throw new IllegalStateException("Current original generation physical lease required");return state;}
    void checkpoint(State state,int count){held();if(count<1||count>64||state.staged()+count>state.plan().expectedRows())throw new IllegalArgumentException("Fixed bounded generation checkpoint required");
        exact(jdbc.update("UPDATE native_demo_usage_generation SET staged_rows=staged_rows+?,lease_until=?,revision=revision+1 WHERE id=? AND status='RUNNING' AND revision=? AND lease_owner=? AND lease_token=?",count,civil(min(clock.instant().plusSeconds(30),state.authorityUntil())),state.id().toString(),state.revision(),state.owner().toString(),state.epoch()));}
    void publish(State state){held();if(state.staged()!=state.plan().expectedRows())throw new IllegalStateException("Complete original generation plan required");exact(jdbc.update("UPDATE native_demo_usage_generation SET status='PUBLISHED',revision=revision+1 WHERE id=? AND status='RUNNING' AND revision=? AND lease_owner=? AND lease_token=? AND staged_rows=expected_rows",state.id().toString(),state.revision(),state.owner().toString(),state.epoch()));}
    void fail(State state,boolean expired){held();exact(jdbc.update("UPDATE native_demo_usage_generation SET status=?,revision=revision+1,cleanup_revision=cleanup_revision+1,cleanup_state='READY',cleanup_next_at=NULL,cleanup_reason=NULL,cleanup_attempts=0 WHERE id=? AND status='RUNNING' AND revision=? AND lease_owner=? AND lease_token=?",expired?"EXPIRED":"FAILED",state.id().toString(),state.revision(),state.owner().toString(),state.epoch()));}
    private static int storedInteger(Map<?,?> input, String name) {
        if (!(input.get(name) instanceof Number number)) throw new IllegalStateException("Invalid persisted generation count");
        return new java.math.BigDecimal(number.toString()).intValueExact();
    }
    private Optional<State> optional(String sql,Object value){var rows=jdbc.query(sql,(rs,n)->{Map<?,?> input=mapper.readValue(rs.getString("input_document"),Map.class);var command=new NativeDemoUsageCommands.Generate(UUID.fromString((String)input.get("commandId")),LocalDate.parse((String)input.get("firstDate")),storedInteger(input,"days"),storedInteger(input,"rowsPerDay"),(String)input.get("productCode"),input.containsKey("targetRows") ? storedInteger(input,"targetRows") : 0, Boolean.TRUE.equals(input.get("clearExisting")));var plan=new NativeDemoGenerationPlan(command,rs.getLong("first_row_id"),mapper);if(!plan.inputHash().equals(rs.getString("input_hash"))||plan.lastId()!=rs.getLong("last_row_id")||plan.expectedRows()!=rs.getLong("expected_rows"))throw new IllegalStateException("Persistent complete generation input changed");Long scope=rs.getObject("scope_id",Long.class);return new State(UUID.fromString(rs.getString("id")),command.commandId(),rs.getLong("subject_id"),rs.getString("scope_type"),scope,plan.inputHash(),rs.getString("definition_hash"),plan,rs.getLong("staged_rows"),rs.getString("status"),rs.getLong("revision"),uuid(rs.getString("delegation_id")),instant(rs.getObject("authority_until",LocalDateTime.class)),uuid(rs.getString("lease_owner")),rs.getLong("lease_token"),instant(rs.getObject("lease_until",LocalDateTime.class)));},value);if(rows.size()>1)throw new IllegalStateException("Duplicate persistent generation identity");return rows.stream().findFirst();}
    private LocalDateTime civil(Instant value){return LocalDateTime.ofInstant(value,zone);}
    private Instant instant(Object value) {
        return switch (value) {
            case null -> null;
            case LocalDateTime time -> time.atZone(zone).toInstant();
            case java.sql.Timestamp timestamp -> timestamp.toLocalDateTime().atZone(zone).toInstant();
            default -> throw new IllegalStateException("Unsupported generation timestamp");
        };
    }
    private static UUID uuid(String value){return value==null?null:UUID.fromString(value);}private static Instant min(Instant left,Instant right){return left.isBefore(right)?left:right;}
    private static void held(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Owned generation transaction required");}private static void exact(int affected){if(affected!=1)throw new IllegalStateException("Current generation CAS changed");}
}
