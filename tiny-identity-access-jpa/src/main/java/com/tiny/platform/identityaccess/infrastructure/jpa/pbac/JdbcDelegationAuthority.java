package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Durable immutable evidence participates in the caller's business/source-fenced transaction. */
public final class JdbcDelegationAuthority implements DelegationAuthority {
    private final JdbcTemplate jdbc;
    private final CurrentAuthority current;
    private final Clock clock;
    private final ZoneId zone;

    public JdbcDelegationAuthority(DataSource source, CurrentAuthority current, Clock clock, ZoneId zone) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(source)); jdbc.setQueryTimeout(5);
        this.current = Objects.requireNonNull(current); this.clock = Objects.requireNonNull(clock); this.zone = Objects.requireNonNull(zone);
    }

    @Override public Delegation capture(List<Binding> bindings, UUID commandId, String workloadPrincipal) {
        if(workloadPrincipal==null || !workloadPrincipal.matches("[a-z][a-z0-9-]{0,127}"))throw new IllegalArgumentException("Explicit registered workload required");
        requireTransaction(); bindings = DelegationAuthority.checkedBindings(bindings); Objects.requireNonNull(commandId);
        var rows = jdbc.query("SELECT id FROM pbac_delegation WHERE command_id=? FOR UPDATE",
            (rs,n) -> UUID.fromString(rs.getString(1)), commandId.toString());
        if (!rows.isEmpty()) {
            var previous = load(rows.getFirst());
            if (parentOf(previous.id()) != null) throw new IllegalStateException("Derived delegation cannot become authenticated submission");
            if(previous.evidence().purpose()!=Purpose.INTERACTIVE)throw new IllegalStateException("Schedule consent cannot become interactive submission");
            requireBinding(previous, bindings); requireAlive(previous);
            current.validateSubmission(bindings, previous.evidence(),workloadPrincipal); requireAlive(previous); return previous;
        }
        var evidence = current.capture(bindings,workloadPrincipal); var result = new Delegation(UUID.randomUUID(), bindings, evidence);
        if(evidence.purpose()!=Purpose.INTERACTIVE)throw new IllegalStateException("Interactive capture cannot issue schedule consent");
        requireAlive(result);
        persist(result,commandId,null);
        current.validateSubmission(bindings, evidence,workloadPrincipal); requireAlive(result); return result;
    }

    @Override public void verifySubmissionCoverage(UUID id,List<Binding> expectedParent,List<Binding> planned,String workload){
        requireTransaction();expectedParent=DelegationAuthority.checkedBindings(expectedParent);planned=DelegationAuthority.checkedBindings(planned);
        if(planned.size()>256)throw new IllegalArgumentException("Bounded fixed-plan validation batch required");
        var original=load(Objects.requireNonNull(id));requireBinding(original,expectedParent);requireAlive(original);
        if(parentOf(id)!=null||original.evidence().purpose()!=Purpose.INTERACTIVE)throw new IllegalStateException("Original interactive parent required");
        var parentBindings=expectedParent;
        for(var binding:planned)if(parentBindings.stream().noneMatch(parent->parent.subjectId()==binding.subjectId()&&parent.scopeType().equals(binding.scopeType())&&Objects.equals(parent.scopeId(),binding.scopeId())&&parent.action().equals(binding.action())&&parent.resourceType().equals(binding.resourceType())))throw new IllegalArgumentException("Plan coverage must retain original subject scope and actions");
        current.validateSubmission(planned,original.evidence(),workload);requireAlive(original);
    }

    @Override public boolean verifyFixedPlanRange(UUID id, List<Binding> expectedParent, String workload) {
        requireTransaction();
        var original = load(Objects.requireNonNull(id));
        var parent = DelegationAuthority.checkedBindings(expectedParent);
        requireBinding(original,parent);
        requireAlive(original);
        if (parentOf(id) != null || original.evidence().purpose() != Purpose.INTERACTIVE)
            throw new IllegalStateException("Original interactive submission required");
        boolean covered = current.coversFixedPlan(parent,original.evidence(),workload);
        requireAlive(original);
        return covered;
    }

    @Override public Delegation captureScheduleConsent(List<Binding> bindings,UUID commandId,Instant consentUntil,String workloadPrincipal) {
        requireTransaction();bindings=DelegationAuthority.checkedBindings(bindings);Objects.requireNonNull(commandId);Objects.requireNonNull(consentUntil);
        if(workloadPrincipal==null || workloadPrincipal.isBlank() || workloadPrincipal.length()>128)throw new IllegalArgumentException("Registered workload required for schedule consent");
        if(consentUntil.getNano()%1000!=0)throw new IllegalArgumentException("Explicit consent deadline requires database microsecond precision");
        if(!clock.instant().isBefore(consentUntil) || consentUntil.isAfter(clock.instant().plus(java.time.Duration.ofDays(30))))
            throw new IllegalArgumentException("Explicit schedule consent must end within 30 days");
        var rows=jdbc.query("SELECT id FROM pbac_delegation WHERE command_id=? FOR UPDATE",(rs,n)->UUID.fromString(rs.getString(1)),commandId.toString());
        if(!rows.isEmpty()) {
            var previous=load(rows.getFirst());requireBinding(previous,bindings);requireAlive(previous);
            if(parentOf(previous.id())!=null || previous.evidence().purpose()!=Purpose.AUTO_SCHEDULE || !consentUntil.equals(previous.evidence().consentUntil()))
                throw new IllegalStateException("Original schedule consent intent differs");
            current.validateScheduleSubmission(bindings,previous.evidence(),workloadPrincipal);requireAlive(previous);return previous;
        }
        var evidence=current.captureSchedule(bindings,consentUntil,workloadPrincipal);
        if(evidence.purpose()!=Purpose.AUTO_SCHEDULE || !consentUntil.equals(evidence.consentUntil()) || !clock.instant().isBefore(evidence.authenticatedUntil()))
            throw new IllegalStateException("Fresh authenticated schedule consent required");
        var result=new Delegation(UUID.randomUUID(),bindings,evidence);requireAlive(result);persist(result,commandId,null);
        current.validateScheduleSubmission(bindings,evidence,workloadPrincipal);requireAlive(result);return result;
    }
    @Override public Delegation derive(UUID parentId,List<Binding> bindings,UUID commandId,String workloadPrincipal) {
        requireTransaction(); bindings=DelegationAuthority.checkedBindings(bindings);
        if(workloadPrincipal==null || workloadPrincipal.isBlank() || workloadPrincipal.length()>128) throw new IllegalArgumentException("Authenticated registered workload required");
        Objects.requireNonNull(commandId);
        var parent=load(Objects.requireNonNull(parentId)); requireAlive(parent);
        var original=parent.bindings().getFirst(); var child=bindings.getFirst();
        if(original.subjectId()!=child.subjectId() || !original.scopeType().equals(child.scopeType()) || !Objects.equals(original.scopeId(),child.scopeId()))
            throw new IllegalStateException("Cross-subject or scope derivation rejected");
        current.validateDerived(parent.bindings(),bindings,parent.evidence(),workloadPrincipal);
        var existing=jdbc.query("SELECT id FROM pbac_delegation WHERE command_id=? FOR UPDATE",(rs,n)->UUID.fromString(rs.getString(1)),commandId.toString());
        if(!existing.isEmpty()) {
            var result=load(existing.getFirst()); requireBinding(result,bindings); requireAlive(result);
            if(!parentId.equals(parentOf(result.id())) || !parent.evidence().equals(result.evidence())) throw new IllegalStateException("Derived original proof differs");
            current.validateDerived(parent.bindings(),bindings,result.evidence(),workloadPrincipal); requireAlive(result); return result;
        }
        var result=new Delegation(UUID.randomUUID(),bindings,parent.evidence()); persist(result,commandId,parentId);
        current.validateDerived(parent.bindings(),bindings,result.evidence(),workloadPrincipal); requireAlive(result); return result;
    }
    @Override public List<Delegation> deriveBatch(UUID parentId,List<List<Binding>> children,UUID commandId,String workloadPrincipal) {
        requireTransaction();Objects.requireNonNull(parentId);Objects.requireNonNull(commandId);
        if(workloadPrincipal==null || workloadPrincipal.isBlank() || workloadPrincipal.length()>128)throw new IllegalArgumentException("Authenticated registered workload required");
        if(children==null || children.isEmpty() || children.size()>2048)throw new IllegalArgumentException("Bounded explicit delegation child batch required");
        children=children.stream().map(DelegationAuthority::checkedBindings).toList();
        var flat=DelegationAuthority.checkedBindings(children.stream().flatMap(List::stream).toList());
        var parent=load(parentId);requireAlive(parent);
        var original=parent.bindings().getFirst();var child=flat.getFirst();
        if(original.subjectId()!=child.subjectId() || !original.scopeType().equals(child.scopeType()) || !Objects.equals(original.scopeId(),child.scopeId()))
            throw new IllegalStateException("Cross-subject or scope batch derivation rejected");
        var found=jdbc.query("SELECT id FROM pbac_delegation WHERE command_id=? FOR UPDATE",(rs,n)->UUID.fromString(rs.getString(1)),commandId.toString());
        var results=new java.util.ArrayList<Delegation>();
        if(!found.isEmpty()) {
            var manifest=load(found.getFirst());requireBinding(manifest,flat);requireAlive(manifest);
            if(!parentId.equals(parentOf(manifest.id())) || !parent.evidence().equals(manifest.evidence()))throw new IllegalStateException("Batch original evidence differs");
            var rows=jdbc.queryForList("SELECT id,command_id FROM pbac_delegation WHERE parent_id=? ORDER BY command_id LIMIT 2049 FOR UPDATE",manifest.id().toString());
            if(rows.size()!=children.size())throw new IllegalStateException("Batch child count changed");
            var byCommand=new java.util.HashMap<String,UUID>();
            for(var row:rows)byCommand.put((String)row.get("command_id"),UUID.fromString((String)row.get("id")));
            for(int position=0;position<children.size();position++) {
                UUID id=byCommand.get(childCommand(commandId,position).toString());
                if(id==null)throw new IllegalStateException("Batch child order changed");
                var result=load(id);requireBinding(result,children.get(position));requireAlive(result);
                if(!parent.evidence().equals(result.evidence()))throw new IllegalStateException("Batch child original proof differs");
                results.add(result);
            }
        } else {
            var manifest=new Delegation(UUID.randomUUID(),flat,parent.evidence());persist(manifest,commandId,parentId);
            for(int position=0;position<children.size();position++) {
                var result=new Delegation(UUID.randomUUID(),children.get(position),parent.evidence());
                persist(result,childCommand(commandId,position),manifest.id());results.add(result);
            }
        }
        // The trusted adapter revalidates original parent and all current children once,
        // while holding source/token/resource locks through the enclosing business commit.
        current.validateDerived(parent.bindings(),flat,parent.evidence(),workloadPrincipal);
        requireAlive(parent);return List.copyOf(results);
    }
    private static UUID childCommand(UUID command,int position) {
        return UUID.nameUUIDFromBytes(("pbac-delegation-child:"+command+":"+position).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private UUID parentOf(UUID id) {
        return jdbc.queryForObject("SELECT parent_id FROM pbac_delegation WHERE id=?",(rs,n)->rs.getString(1)==null?null:UUID.fromString(rs.getString(1)),id.toString());
    }
    private void persist(Delegation result,UUID commandId,UUID parentId) {
        var evidence=result.evidence(); var bindings=result.bindings();
        if (jdbc.update("INSERT INTO pbac_delegation(id,command_id,parent_id,source_proof,token_security_version,token_not_before,authenticated_until,expires_at,created_at,delegation_purpose,consent_until) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            result.id().toString(), commandId.toString(), parentId==null?null:parentId.toString(), evidence.sourceProof(), evidence.tokenSecurityVersion(), local(evidence.tokenNotBefore()),
            local(evidence.authenticatedUntil()), local(evidence.expiresAt()), local(clock.instant()),evidence.purpose().name(),evidence.consentUntil()==null?null:local(evidence.consentUntil())) != 1) throw new IllegalStateException("Delegation insert failed");
        for(int offset=0;offset<bindings.size();offset+=64){
            var batch=bindings.subList(offset,Math.min(offset+64,bindings.size()));var values=new java.util.ArrayList<Object>();
            for(int n=0;n<batch.size();n++){var binding=batch.get(n);java.util.Collections.addAll(values,result.id().toString(),offset+n,binding.subjectId(),binding.scopeType(),binding.scopeId(),binding.action(),binding.resourceType(),binding.resourceId(),binding.resourceRevision(),binding.inputHash());}
            String placeholders=String.join(",",java.util.Collections.nCopies(batch.size(),"(?,?,?,?,?,?,?,?,?,?)"));
            if(jdbc.update("INSERT INTO pbac_delegation_claim(delegation_id,position_no,subject_id,scope_type,scope_id,action_code,resource_type,resource_id,resource_revision,input_hash) VALUES"+placeholders,values.toArray())!=batch.size())throw new IllegalStateException("Exact bounded delegation claim batch required");
        }

    }

    @Override public Delegation revalidate(UUID id, List<Binding> expected, String workloadPrincipal, Stage stage) {
        requireTransaction(); expected = DelegationAuthority.checkedBindings(expected);
        if (workloadPrincipal == null || workloadPrincipal.isBlank() || workloadPrincipal.length() > 128 || stage == null)
            throw new IllegalArgumentException("Registered authenticated workload and execution stage required");
        var result = load(Objects.requireNonNull(id)); requireBinding(result, expected); requireAlive(result,true);
        current.validate(expected, result.evidence(), workloadPrincipal, stage); requireAlive(result,true); return result;
    }

    @Override public Verified revalidateAndReadFacts(UUID id,List<Binding> expected,String workloadPrincipal,Stage stage) {
        requireTransaction();expected=DelegationAuthority.checkedBindings(expected);
        if(workloadPrincipal==null||workloadPrincipal.isBlank()||workloadPrincipal.length()>128||stage==null)throw new IllegalArgumentException("Registered authenticated workload and execution stage required");
        var original=load(Objects.requireNonNull(id));requireBinding(original,expected);requireAlive(original,true);
        if(!(current instanceof com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts reader))throw new IllegalStateException("Mandatory trusted original-facts adapter required");
        var facts=reader.validateAndRead(expected,original.evidence(),workloadPrincipal,stage);requireAlive(original,true);
        if(!clock.instant().isBefore(facts.authorityUntil()))throw new IllegalStateException("Validated original authority expired");
        return new Verified(original,facts);
    }

    private Delegation load(UUID id) {
        var evidence = jdbc.query("SELECT source_proof,token_security_version,token_not_before,authenticated_until,expires_at,delegation_purpose,consent_until FROM pbac_delegation WHERE id=? FOR UPDATE",
            (rs,n) -> new Evidence(rs.getString(1),rs.getString(2),instant(rs.getObject(3,LocalDateTime.class)),
                instant(rs.getObject(4,LocalDateTime.class)),instant(rs.getObject(5,LocalDateTime.class)),Purpose.valueOf(rs.getString(6)),rs.getObject(7,LocalDateTime.class)==null?null:instant(rs.getObject(7,LocalDateTime.class))),id.toString());
        if (evidence.size() != 1) throw new OriginalDelegationUnavailable(id,OriginalDelegationUnavailable.Reason.NOT_FOUND);
        var claims = jdbc.query("SELECT subject_id,scope_type,scope_id,action_code,resource_type,resource_id,resource_revision,input_hash FROM pbac_delegation_claim WHERE delegation_id=? ORDER BY position_no LIMIT 2049 FOR UPDATE",
            (rs,n) -> new Binding(rs.getLong(1),rs.getString(2),rs.getObject(3,Long.class),rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8)),id.toString());
        return new Delegation(id,claims,evidence.getFirst());
    }
    private void requireBinding(Delegation original,List<Binding> expected) {
        if (!original.bindings().equals(expected)) throw new OriginalDelegationUnavailable(original.id(),OriginalDelegationUnavailable.Reason.BINDING_CHANGED);
    }
    private void requireAlive(Delegation delegation) {
        requireAlive(delegation,false);
    }
    /** Typed expiry is restricted to a locked original load after exact binding verification. */
    private void requireAlive(Delegation delegation,boolean verifiedStoredBinding) {
        var now = clock.instant();
        var evidence=delegation.evidence();
        var authenticationBoundary=evidence.purpose()==Purpose.INTERACTIVE?evidence.authenticatedUntil():evidence.consentUntil();
        var deadline=evidence.expiresAt().isBefore(authenticationBoundary)?evidence.expiresAt():authenticationBoundary;
        if (!now.isBefore(deadline)) {
            if(verifiedStoredBinding)throw new OriginalDelegationExpired(delegation.id(),deadline,now);
            throw new IllegalStateException("Delegation expired");
        }
    }
    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Owned fenced business transaction required");
    }
    private LocalDateTime local(Instant value) { return LocalDateTime.ofInstant(value,zone); }
    private Instant instant(LocalDateTime value) { return value.atZone(zone).toInstant(); }
}
