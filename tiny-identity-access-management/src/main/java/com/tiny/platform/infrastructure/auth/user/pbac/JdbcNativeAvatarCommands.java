package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Native scoped images, exact profile membership, current final PDP and atomic command receipts. */
public final class JdbcNativeAvatarCommands implements NativeAvatarCommands,AutoCloseable {
    public record Mutation(long actor,String scopeType,Long tenant,UUID commandId,String action,String payloadHash,View before,View after){}
    private record OutputLease(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original,
        List<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof> sourceProofs,String action,View image,Instant until,boolean accountSelfService){}
    private final java.util.concurrent.ScheduledExecutorService expiry=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{var thread=new Thread(r,"native-avatar-output-expiry");thread.setDaemon(true);return thread;});
    private final java.util.concurrent.ConcurrentMap<UUID,OutputLease> outputs=new java.util.concurrent.ConcurrentHashMap<>();
    private final NativeAvatarPreviewStore previews;private final tools.jackson.databind.ObjectMapper previewMapper=new tools.jackson.databind.ObjectMapper();
    private final JdbcTemplate jdbc;private final NativeAvatarAuthority authority;private final Consumer<Mutation> audit;
    private final java.util.function.BiConsumer<Long,Long> quota;
    public JdbcNativeAvatarCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,org.springframework.transaction.PlatformTransactionManager manager,
            com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore releases,
            com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,
            Consumer<java.util.List<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>> decisionAudit,
            Consumer<Mutation> mutationAudit,java.util.function.BiConsumer<Long,Long> quota,com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Gate verification){
        this(source,new NativeAvatarAuthority(freshness,source,manager,releases,registry,clock,zone,recentAge,decisionAudit,verification),mutationAudit,quota);
    }
    JdbcNativeAvatarCommands(DataSource source,NativeAvatarAuthority authority,Consumer<Mutation> audit,java.util.function.BiConsumer<Long,Long> quota){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);previews=new NativeAvatarPreviewStore(source,authority.clock);this.authority=Objects.requireNonNull(authority);this.audit=Objects.requireNonNull(audit);this.quota=Objects.requireNonNull(quota);expiry.scheduleWithFixedDelay(()->{Instant now=this.authority.clock.instant();outputs.entrySet().removeIf(e->!now.isBefore(e.getValue().until()));},50,50,java.util.concurrent.TimeUnit.MILLISECONDS); }
    @Override
    public boolean hasOwnAvatar() {
        String action = readAction();
        return authority.execute(Set.of(action), true, context -> {
            // The account self-service fence already holds this actor's active account and membership.
            var rows = jdbc.query("""
                SELECT p.revision AS profile_revision, COALESCE(a.revision, 0) AS avatar_revision,
                       COALESCE(a.present, 0) AS present, COALESCE(a.size_bytes, 0) AS size_bytes,
                       a.content_type, a.content_sha256,
                       CASE WHEN a.present = 1 THEN BINARY a.content_type = BINARY 'image/png'
                             AND a.size_bytes BETWEEN 1 AND 1048576
                             AND a.size_bytes = OCTET_LENGTH(a.content_bytes)
                             AND BINARY a.content_sha256 = BINARY SHA2(a.content_bytes, 256)
                            ELSE TRUE END AS intact
                FROM user_scope_profile p
                LEFT JOIN user_scope_avatar a ON a.user_id = p.user_id AND a.scope_key = p.scope_key
                    AND BINARY a.scope_key = BINARY p.scope_key
                WHERE p.user_id = ? AND p.scope_key = BINARY ? FOR SHARE
                """, (rs, index) -> {
                    if (!rs.getBoolean("intact")) throw new IllegalStateException("Stored scoped avatar integrity failed");
                    return new AvatarFacts(Long.toString(context.actor), "ACTIVE", rs.getString("profile_revision"),
                        rs.getString("avatar_revision"), rs.getBoolean("present"), rs.getLong("size_bytes"),
                        rs.getString("content_type"), rs.getString("content_sha256"));
                }, context.actor, key(context));
            if (rows.size() != 1) throw NativeAvatarAuthority.denied();
            AvatarFacts facts = rows.getFirst();
            decide(context, action, facts, facts);
            return facts.present();
        });
    }
    private String readAction() {
        var registry = authority.operationRegistry().snapshot();
        return action(registry.requireExecutionPoint("avatar.read").action(),
            registry.requireExecutionPoint("platform-avatar.read").action());
    }
    public View readOwn(){return read(null);}
    public View readScoped(long userId){if(userId<=0)throw new IllegalArgumentException("Stable user required");return read(userId);}
    private View read(Long target){String action=readAction();return authority.execute(Set.of(action),target==null,c->{var row=load(c,target==null?c.actor:target);decide(c,action,row,row);return output(c,action,row);});}
    private View output(NativeAvatarAuthority.Context c,String action,View row){
        if(!row.present())return row;
        var proof=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var sources=c.accountSelfService?List.<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof>of():c.sourceProofs(action);if(!c.accountSelfService&&sources.isEmpty())throw NativeAvatarAuthority.denied();if(sources.size()>64||sources.stream().mapToLong(v->v.conditionDocument().length()).sum()>65536||sources.stream().mapToLong(v->v.lineage().size()).sum()>1024)throw new IllegalStateException("Avatar original source evidence budget exceeded");
        Instant until=authority.clock.instant().plusSeconds(5);if(proof.authenticationUntil().isBefore(until))until=proof.authenticationUntil();if(proof.authorityUntil().isBefore(until))until=proof.authorityUntil();for(var source:sources)if(source.endsAt().isBefore(until))until=source.endsAt();
        UUID id=UUID.randomUUID();var value=new View(row.subjectId(),row.scopeType(),row.scopeId(),row.userId(),row.profileRevision(),row.revision(),row.membershipStatus(),true,row.contentType(),row.size(),row.contentSha256(),row.content(),until,id);
        synchronized(outputs){Instant now=authority.clock.instant();outputs.entrySet().removeIf(e->!now.isBefore(e.getValue().until()));if(outputs.size()>=32||outputs.values().stream().filter(v->v.original().subjectId()==c.actor).count()>=2)throw new IllegalStateException("Avatar output capacity exhausted");outputs.put(id,new OutputLease(proof,List.copyOf(sources),action,value,until,c.accountSelfService));}
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public void afterCompletion(int status){if(status!=STATUS_COMMITTED)outputs.remove(id);}});return value;
    }
    public void close(){expiry.shutdownNow();outputs.clear();}
    public void closeOutput(UUID id){if(id!=null)outputs.remove(id);}
    public Instant checkpointOutput(UUID id){
        var lease=id==null?null:outputs.get(id);if(lease==null||!authority.clock.instant().isBefore(lease.until())){closeOutput(id);throw NativeAvatarAuthority.denied();}
        var previousSecurity=org.springframework.security.core.context.SecurityContextHolder.getContext();Long tenant=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveTenantId(),scope=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeId();String type=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType(),source=com.tiny.platform.core.oauth.tenant.TenantContext.getTenantSource();
        var original=lease.original();var security=org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        var factors=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors());
        security.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(new com.tiny.platform.core.oauth.model.SecurityUser(original.subjectId(),original.tenantId(),"avatar-original-subject","",factors,true,true,true,true),null,factors));
        try(var held=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original)){
            org.springframework.security.core.context.SecurityContextHolder.setContext(security);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(original.tenantId());com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType(original.scopeType());com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(original.scopeId());
            return authority.execute(Set.of(lease.action()),lease.accountSelfService(),c->{
                if(!authority.clock.instant().isBefore(lease.until())||(!lease.accountSelfService()&&!c.sourceProofs(lease.action()).containsAll(lease.sourceProofs())))throw NativeAvatarAuthority.denied();
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public void beforeCommit(boolean readOnly){if(!authority.clock.instant().isBefore(lease.until())||outputs.get(id)!=lease)throw NativeAvatarAuthority.denied();}});
                assertCurrentOutput(c,lease.image());decide(c,lease.action(),lease.image(),lease.image());return c.deadline;
            });
        }catch(RuntimeException failure){closeOutput(id);throw failure;}finally{
            org.springframework.security.core.context.SecurityContextHolder.setContext(previousSecurity);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(tenant);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType(type);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(scope);com.tiny.platform.core.oauth.tenant.TenantContext.setTenantSource(source);
        }
    }
    public Prepared prepareUpload(PrepareUpload command){Objects.requireNonNull(command);return prepare(command.commandId(),command.expectedRevision(),command.expected(),BoundedAvatarImage.normalize(command.content(),command.declaredContentType()));}
    public Prepared prepareDelete(PrepareDelete command){Objects.requireNonNull(command);return prepare(command.commandId(),command.expectedRevision(),command.expected(),null);}
    private Prepared prepare(UUID command,String expected,Expected browser,BoundedAvatarImage.Image image){revision(expected);String mutation=image==null?action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.delete")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.delete")).action())):action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.write")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.write")).action()));String read=action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.read")).action()));return authority.execute(Set.of(read,mutation),true,c->{
        if(!browser.expectedActorId().equals(Long.toString(c.actor))||!browser.expectedScopeType().equals(c.scopeType)||!Objects.equals(browser.expectedScopeId(),c.tenant==null?null:c.tenant.toString()))throw NativeAvatarAuthority.denied();
        var before=load(c,c.actor);if(!before.revision().equals(expected))throw new Conflict();decide(c,read,before,before);long next=Math.addExact(revision(expected),1);var proposed=view(c,before.userId(),before.profileRevision(),Long.toString(next),before.membershipStatus(),image==null?null:image.bytes(),image==null?null:image.sha256());decide(c,mutation,before,proposed);
        String payload=JdbcNativeIdentityProfiles.digest(mutation,expected,image==null?"ABSENT":image.sha256());var receipt=previews.prepare(new NativeAvatarPreviewStore.Expected(browser.expectedActorId(),browser.expectedScopeType(),browser.expectedScopeId()),command,mutation,payload,expected,before.profileRevision(),NativeAvatarPreviewEvidence.digest(c,previewMapper),c.release.epoch(),c.deadline);return new Prepared(receipt.previewId(),receipt.commandId(),receipt.sourceHash(),receipt.releaseEpoch(),receipt.expiresAt());});}
    public View uploadOwn(Upload command){Objects.requireNonNull(command);return write(command.commandId(),command.previewId(),BoundedAvatarImage.normalize(command.content(),command.declaredContentType()));}
    public View deleteOwn(Delete command){Objects.requireNonNull(command);return write(command.commandId(),command.previewId(),null);}
    private View write(UUID commandId,UUID previewId,BoundedAvatarImage.Image image){
        String action=image==null?action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.delete")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.delete")).action())):action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.write")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.write")).action()));
        String read=action(((authority.operationRegistry()).requireExecutionPoints(Set.of("avatar.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("platform-avatar.read")).action()));
        return authority.execute(Set.of(read,action),true,c->{
            // Every writer locks tenant before scoped image; concurrent profile/quota/export writers use the same order.
            if(c.tenant!=null&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? FOR UPDATE",Long.class,c.tenant).size()!=1)throw NativeAvatarAuthority.denied();
            var prepared=previews.load(previewId,commandId,NativeAvatarPreviewEvidence.digest(c,previewMapper),c.release.epoch());if(!action.equals(prepared.action()))throw new Conflict();String expected=prepared.avatarRevision();long revision=revision(expected);
            var before=load(c,c.actor);if(!before.profileRevision().equals(prepared.profileRevision()))throw new Conflict();decide(c,read,before,before);
            String payload=JdbcNativeIdentityProfiles.digest(action,expected,image==null?"ABSENT":image.sha256());
            if(!payload.equals(prepared.inputHash()))throw new Conflict();
            var receipts=jdbc.queryForList("SELECT subject_id,scope_key,action,payload_sha256,result_revision FROM pbac_avatar_command_receipt WHERE command_id=? FOR UPDATE",commandId.toString());
            if(!receipts.isEmpty()){
                var receipt=receipts.getFirst();if(!receipt.get("subject_id").toString().equals(Long.toString(c.actor))||!receipt.get("scope_key").equals(key(c))||!receipt.get("action").equals(action)||!receipt.get("payload_sha256").equals(payload)||!receipt.get("result_revision").toString().equals(before.revision())||before.present()!=(image!=null)||image!=null&&!image.sha256().equals(before.contentSha256()))throw new Conflict();
                decide(c,action,before,before);return before;
            }
            if(prepared.consumed()||!before.revision().equals(expected))throw new Conflict();
            long next=Math.addExact(revision,1);byte[] bytes=image==null?null:image.bytes();
            var proposed=view(c,before.userId(),before.profileRevision(),Long.toString(next),before.membershipStatus(),bytes,image==null?null:image.sha256());
            decide(c,action,before,proposed);
            if(c.tenant!=null&&bytes!=null)quota.accept(c.tenant,Math.max(0,bytes.length-before.size()));
            if(revision==0){
                if(jdbc.update("INSERT INTO user_scope_avatar(user_id,scope_type,tenant_id,revision,present,content_type,content_sha256,content_bytes,size_bytes) VALUES(?,?,?,?,?,?,?,?,?)",c.actor,c.scopeType,c.tenant,next,bytes!=null,bytes==null?null:"image/png",image==null?null:image.sha256(),bytes,bytes==null?0:bytes.length)!=1)throw new Conflict();
            }else if(jdbc.update("UPDATE user_scope_avatar SET revision=?,present=?,content_type=?,content_sha256=?,content_bytes=?,size_bytes=?,updated_at=CURRENT_TIMESTAMP(6) WHERE user_id=? AND BINARY scope_key=BINARY ? AND revision=?",next,bytes!=null,bytes==null?null:"image/png",image==null?null:image.sha256(),bytes,bytes==null?0:bytes.length,c.actor,key(c),revision)!=1)throw new Conflict();
            var after=load(c,c.actor);decide(c,action,before,after);
            jdbc.update("INSERT INTO pbac_avatar_command_receipt(command_id,subject_id,scope_type,scope_key,action,user_id,payload_sha256,result_revision) VALUES(?,?,?,?,?,?,?,?)",commandId.toString(),c.actor,c.scopeType,key(c),action,c.actor,payload,next);
            audit.accept(new Mutation(c.actor,c.scopeType,c.tenant,commandId,action,payload,before,after));previews.consume(prepared);return after;
        });
    }
    private void assertCurrentOutput(NativeAvatarAuthority.Context c,View expected){
        long target=Long.parseLong(expected.userId());
        if(jdbc.queryForList("SELECT id FROM user WHERE id=? AND enabled=1 AND account_non_locked=1 AND account_non_expired=1 FOR SHARE",Long.class,target).size()!=1)throw NativeAvatarAuthority.denied();
        if(c.tenant!=null){if(jdbc.queryForList("SELECT status FROM tenant_user WHERE user_id=? AND tenant_id=? AND status='ACTIVE' AND (joined_at IS NULL OR joined_at<=?) AND (left_at IS NULL OR left_at>?) FOR SHARE",String.class,target,c.tenant,LocalDateTime.ofInstant(authority.clock.instant(),authority.zone),LocalDateTime.ofInstant(authority.clock.instant(),authority.zone)).size()!=1)throw NativeAvatarAuthority.denied();}
        else if(jdbc.queryForList("SELECT user_id FROM platform_user_profile WHERE user_id=? AND status='ACTIVE' FOR SHARE",Long.class,target).size()!=1)throw NativeAvatarAuthority.denied();
        var profiles=jdbc.queryForList("SELECT CAST(revision AS CHAR) FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",String.class,target,key(c));if(profiles.size()!=1||!profiles.getFirst().equals(expected.profileRevision()))throw NativeAvatarAuthority.denied();
        var rows=jdbc.queryForList("SELECT revision,content_type,content_sha256,size_bytes,OCTET_LENGTH(content_bytes) actual_size FROM user_scope_avatar WHERE user_id=? AND BINARY scope_key=BINARY ? AND present=1 FOR SHARE",target,key(c));
        if(rows.size()!=1)throw NativeAvatarAuthority.denied();var row=rows.getFirst();if(!row.get("revision").toString().equals(expected.revision())||!Objects.equals(row.get("content_type"),expected.contentType())||!Objects.equals(row.get("content_sha256"),expected.contentSha256())||((Number)row.get("size_bytes")).longValue()!=expected.size()||((Number)row.get("actual_size")).longValue()!=expected.size())throw NativeAvatarAuthority.denied();
    }
    private View load(NativeAvatarAuthority.Context c,long target){
        var identity=jdbc.queryForList("SELECT id FROM user WHERE id=? AND enabled=1 AND account_non_locked=1 AND account_non_expired=1 FOR SHARE",Long.class,target);if(identity.size()!=1)throw NativeAvatarAuthority.denied();
        String membership="ACTIVE";
        if(c.tenant!=null){var members=jdbc.queryForList("SELECT status FROM tenant_user WHERE user_id=? AND tenant_id=? AND (joined_at IS NULL OR joined_at<=?) AND (left_at IS NULL OR left_at>?) FOR SHARE",String.class,target,c.tenant,LocalDateTime.ofInstant(authority.clock.instant(),authority.zone),LocalDateTime.ofInstant(authority.clock.instant(),authority.zone));if(members.size()!=1||!"ACTIVE".equals(members.getFirst()))throw NativeAvatarAuthority.denied();membership=members.getFirst();}else if(jdbc.queryForList("SELECT user_id FROM platform_user_profile WHERE user_id=? AND status='ACTIVE' FOR SHARE",Long.class,target).size()!=1)throw NativeAvatarAuthority.denied();
        var profiles=jdbc.queryForList("SELECT CAST(revision AS CHAR) FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",String.class,target,key(c));if(profiles.size()!=1)throw NativeAvatarAuthority.denied();
        var rows=jdbc.queryForList("SELECT revision,present,content_type,content_sha256,content_bytes,size_bytes FROM user_scope_avatar WHERE user_id=? AND BINARY scope_key=BINARY ? FOR UPDATE",target,key(c));
        if(rows.isEmpty())return view(c,Long.toString(target),profiles.getFirst(),"0",membership,null,null);
        if(rows.size()!=1)throw NativeAvatarAuthority.denied();var row=rows.getFirst();boolean present=((Number)row.get("size_bytes")).longValue()>0;byte[] bytes=(byte[])row.get("content_bytes");String hash=(String)row.get("content_sha256");
        if(present&&(!"image/png".equals(row.get("content_type"))||bytes==null||bytes.length!=((Number)row.get("size_bytes")).longValue()||!sha(bytes).equals(hash)))throw new IllegalStateException("Stored scoped avatar integrity failed");
        return view(c,Long.toString(target),profiles.getFirst(),row.get("revision").toString(),membership,present?bytes:null,present?hash:null);
    }
    private View view(NativeAvatarAuthority.Context c,String user,String profile,String revision,String membership,byte[] bytes,String hash){Instant output=authority.clock.instant().plusSeconds(1);if(c.deadline.isBefore(output))output=c.deadline;return new View(Long.toString(c.actor),c.scopeType,c.tenant==null?null:c.tenant.toString(),user,profile,revision,membership,bytes!=null,bytes==null?null:"image/png",bytes==null?0:bytes.length,hash,bytes,output,null);}
    private record AvatarFacts(String userId, String membershipStatus, String profileRevision, String revision,
                               boolean present, long size, String contentType, String contentSha256) {
        static AvatarFacts from(View image) {
            return new AvatarFacts(image.userId(), image.membershipStatus(), image.profileRevision(), image.revision(),
                image.present(), image.size(), image.contentType(), image.contentSha256());
        }
    }
    private void decide(NativeAvatarAuthority.Context c, String action, View before, View after) {
        AvatarFacts previous = AvatarFacts.from(before);
        decide(c, action, previous, before == after ? previous : AvatarFacts.from(after));
    }
    private void decide(NativeAvatarAuthority.Context c,String action,AvatarFacts before,AvatarFacts after){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(before.userId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(before.userId().equals(Long.toString(c.actor))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text(before.membershipStatus()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"profileRevision")),new PolicyModel.Text(before.profileRevision()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(before.revision()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"present")),new PolicyModel.Flag(before.present()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"sizeBytes")),new PolicyModel.IntegerValue(before.size()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentType")),new PolicyModel.Text(before.contentType()==null?"ABSENT":before.contentType()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256")),new PolicyModel.Text(before.contentSha256()==null?"ABSENT":before.contentSha256()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision")),new PolicyModel.Text(after.revision()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedPresent")),new PolicyModel.Flag(after.present()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedSizeBytes")),new PolicyModel.IntegerValue(after.size()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedContentType")),new PolicyModel.Text(after.contentType()==null?"ABSENT":after.contentType()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedContentSha256")),new PolicyModel.Text(after.contentSha256()==null?"ABSENT":after.contentSha256()));c.decide(action,key(c)+":"+before.userId(),facts);
    }
    private static long revision(String value){if(value==null||!value.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical avatar revision required");return Long.parseLong(value);}
    private static String action(String tenant,String platform){return "PLATFORM".equals(com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType())?platform:tenant;}
    private static String key(NativeAvatarAuthority.Context c){return c.tenant==null?"PLATFORM":"TENANT:"+c.tenant;}
    private static String sha(byte[] bytes){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}catch(java.security.NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}}
}
