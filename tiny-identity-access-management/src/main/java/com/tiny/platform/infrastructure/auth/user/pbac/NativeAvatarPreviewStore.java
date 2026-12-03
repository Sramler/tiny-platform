package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Persisted confirmation assertions never supply authority or manufacture an original request. */
final class NativeAvatarPreviewStore {
    record Expected(String expectedActorId,String expectedScopeType,String expectedScopeId) {
        Expected {if(expectedActorId==null||!expectedActorId.matches("[1-9][0-9]*")||!("PLATFORM".equals(expectedScopeType)?expectedScopeId==null:"TENANT".equals(expectedScopeType)&&expectedScopeId!=null&&expectedScopeId.matches("[1-9][0-9]*")))throw new IllegalArgumentException("Exact expected browser identity and scope required");Long.parseLong(expectedActorId);if(expectedScopeId!=null)Long.parseLong(expectedScopeId);}
    }
    record Prepared(UUID previewId,UUID commandId,String sourceHash,String releaseEpoch,Instant expiresAt) {}
    record Held(UUID previewId,UUID commandId,String action,String inputHash,String avatarRevision,String profileRevision,Instant expiresAt,boolean consumed) {}
    private final JdbcTemplate jdbc;private final Clock clock;
    NativeAvatarPreviewStore(DataSource source,Clock clock){jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);this.clock=Objects.requireNonNull(clock);}
    Prepared prepare(Expected expected,UUID command,String action,String inputHash,String avatarRevision,String profileRevision,String sourceHash,long releaseEpoch,Instant sourceUntil){
        var original=held(expected);Objects.requireNonNull(command);hash(inputHash);hash(sourceHash);Objects.requireNonNull(action);Objects.requireNonNull(avatarRevision);Objects.requireNonNull(profileRevision);
        Instant until=clock.instant().plusSeconds(300);for(Instant limit:List.of(original.authenticationUntil(),original.authorityUntil(),sourceUntil))if(limit.isBefore(until))until=limit;
        if(!clock.instant().isBefore(until))throw denied();Instant retain=original.authenticationUntil();if(original.authorityUntil().isAfter(retain))retain=original.authorityUntil();if(until.isAfter(retain))retain=until;
        if(jdbc.queryForList("SELECT singleton FROM pbac_avatar_prepared_budget WHERE singleton=1 FOR UPDATE",Integer.class).size()!=1)throw new IllegalStateException("Avatar preview budget state required");
        if(!jdbc.queryForList("SELECT command_id FROM pbac_avatar_command_receipt WHERE command_id=? FOR SHARE",String.class,command.toString()).isEmpty())throw denied();
        var prior=jdbc.queryForList("SELECT preview_id FROM pbac_avatar_prepared_command WHERE command_id=? FOR UPDATE",String.class,command.toString());if(!prior.isEmpty()){var value=load(UUID.fromString(prior.getFirst()),command,sourceHash,releaseEpoch);if(!value.action().equals(action)||!value.inputHash().equals(inputHash)||!value.avatarRevision().equals(avatarRevision)||!value.profileRevision().equals(profileRevision))throw denied();return new Prepared(value.previewId(),command,sourceHash,Long.toString(releaseEpoch),value.expiresAt());}
        Long global=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_avatar_prepared_command WHERE status='PREPARED' AND expires_at>? FOR SHARE",Long.class,utc(clock.instant())),actor=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_avatar_prepared_command WHERE subject_id=? AND status='PREPARED' AND expires_at>? FOR SHARE",Long.class,original.subjectId(),utc(clock.instant()));if(global==null||actor==null||global>=1024||actor>=32)throw new IllegalStateException("Avatar preparation capacity exhausted");UUID id=UUID.randomUUID();
        if(jdbc.update("INSERT INTO pbac_avatar_prepared_command(preview_id,command_id,subject_id,scope_type,scope_id,action,input_sha256,avatar_revision,profile_revision,source_sha256,release_epoch,expires_at,retain_until,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'PREPARED',?)",id.toString(),command.toString(),original.subjectId(),original.scopeType(),original.scopeId(),action,inputHash,avatarRevision,profileRevision,sourceHash,releaseEpoch,utc(until),utc(retain),utc(clock.instant()))!=1)throw denied();
        guard(until);return new Prepared(id,command,sourceHash,Long.toString(releaseEpoch),until);
    }
    Held load(UUID previewId,UUID command,String sourceHash,long releaseEpoch){
        var original=held(null);Objects.requireNonNull(previewId);Objects.requireNonNull(command);hash(sourceHash);
        var rows=jdbc.queryForList("SELECT * FROM pbac_avatar_prepared_command WHERE preview_id=? FOR UPDATE",previewId.toString());if(rows.size()!=1)throw denied();var row=rows.getFirst();Long scope=row.get("scope_id")==null?null:((Number)row.get("scope_id")).longValue();Instant until=databaseInstant(row.get("expires_at"));
        if(((Number)row.get("subject_id")).longValue()!=original.subjectId()||!original.scopeType().equals(row.get("scope_type"))||!Objects.equals(original.scopeId(),scope)||!command.toString().equals(row.get("command_id")))throw denied();
        if(!sourceHash.equals(row.get("source_sha256")))throw new AccessDeniedException("Avatar confirmation authentication evidence changed");
        if(releaseEpoch!=((Number)row.get("release_epoch")).longValue())throw new AccessDeniedException("Avatar confirmation policy version changed");
        if(!clock.instant().isBefore(until))throw new AccessDeniedException("Avatar confirmation expired");
        if(!Set.of("PREPARED","COMMITTED").contains(row.get("status")))throw denied();guard(until);
        return new Held(previewId,command,row.get("action").toString(),row.get("input_sha256").toString(),row.get("avatar_revision").toString(),row.get("profile_revision").toString(),until,"COMMITTED".equals(row.get("status")));
    }
    void consume(Held value){held(null);if(value.consumed())throw denied();guard(value.expiresAt());if(jdbc.update("UPDATE pbac_avatar_prepared_command SET status='COMMITTED' WHERE preview_id=? AND status='PREPARED'",value.previewId().toString())!=1)throw denied();}
    private VerifiedCredentialContext.Snapshot held(Expected expected){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()==null||TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()!=java.sql.Connection.TRANSACTION_REPEATABLE_READ)throw new IllegalStateException("Preview requires owning RR source-fenced transaction");var value=VerifiedCredentialContext.current();if(value==null||value.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw denied();if(expected!=null&&(!expected.expectedActorId().equals(Long.toString(value.subjectId()))||!expected.expectedScopeType().equals(value.scopeType())||!Objects.equals(expected.expectedScopeId(),value.scopeId()==null?null:value.scopeId().toString())))throw denied();return value;}
    private void guard(Instant until){TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw denied();}});}
    private static Instant databaseInstant(Object value){if(value instanceof LocalDateTime date)return date.toInstant(ZoneOffset.UTC);if(value instanceof java.sql.Timestamp timestamp)return timestamp.toLocalDateTime().toInstant(ZoneOffset.UTC);throw new IllegalStateException("Invalid persisted UTC expiry");}
    private static LocalDateTime utc(Instant value){return LocalDateTime.ofInstant(value,ZoneOffset.UTC);}
    private static void hash(String value){if(value==null||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Canonical server digest required");}
    private static AccessDeniedException denied(){return new AccessDeniedException("Original avatar confirmation changed or expired");}
}
