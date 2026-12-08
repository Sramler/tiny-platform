package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.workflow.api.WorkflowDirectAssignment;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.HashMap;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

final class DirectAssignmentAuthority {
    private static final String RESOURCE = "workflow-task";
    private final List<WorkflowDirectAssignment> workflows;
    private final ZoneId storedTimeZone;

    record Candidate(String taskId, String definitionId, long assignmentId, Instant end) {
        Instant expiresBy(Instant deadline) {
            return end != null && end.isBefore(deadline) ? end : deadline;
        }
    }

    DirectAssignmentAuthority(List<WorkflowDirectAssignment> workflows) {
        this(workflows, java.time.ZoneOffset.UTC);
    }

    DirectAssignmentAuthority(List<WorkflowDirectAssignment> workflows, ZoneId storedTimeZone) {
        this.workflows = List.copyOf(workflows);
        this.storedTimeZone = storedTimeZone;
        if (this.workflows.stream().map(WorkflowDirectAssignment::processKey).distinct().count() != this.workflows.size()) {
            throw new IllegalArgumentException("Duplicate direct-assignment workflow");
        }
    }

    boolean enabled() {
        return !workflows.isEmpty();
    }

    List<String> definitions(JdbcTemplate jdbc, String tenant) {
        return workflows.stream().flatMap(workflow -> jdbc.queryForList("""
            SELECT ID_ FROM ACT_RE_PROCDEF WHERE BINARY KEY_=BINARY ? AND TENANT_ID_ <=> ?
            """, String.class, workflow.processKey(), tenant).stream()
            .filter(id -> workflow.verifiesDefinition(id, tenant))).toList();
    }

    boolean owns(String key, String definition, String tenant) {
        return workflows.stream().anyMatch(workflow -> workflow.processKey().equals(key)
            && workflow.verifiesDefinition(definition, tenant));
    }

    PolicyModel.Grant grant(WorkflowScopeAuthority.Subject subject, String action,
                           String definition, String taskId, Instant now, Instant expires) {
        String actor = Long.toString(subject.actor());
        var conditions = new java.util.ArrayList<>(List.of(
            equal("processDefinitionId", new PolicyModel.Text(definition)),
            equal("assigneeId", new PolicyModel.Text(actor)),
            equal("unassigned", new PolicyModel.Flag(false)),
            equal("suspended", new PolicyModel.Flag(false))));
        if (taskId != null) conditions.add(equal("taskId", new PolicyModel.Text(taskId)));
        String source = "workflow-direct-assignment:" + (taskId == null ? definition : taskId);
        return new PolicyModel.Grant(source, source, actor, subject.scope(), action, RESOURCE,
            new PolicyModel.All(List.copyOf(conditions)), now, expires,
            new PolicyModel.SourceAuthorization(source, subject.scope(), action, RESOURCE, List.of()));
    }

    List<Candidate> candidates(JdbcTemplate jdbc, WorkflowScopeAuthority.Subject subject,
                               List<String> definitions, Instant now, String taskId, boolean locked) {
        if (subject.tenant() != null || definitions.isEmpty()) return List.of();
        var localNow = LocalDateTime.ofInstant(now, storedTimeZone);
        var suffix = (taskId == null ? "" : " AND BINARY t.ID_=BINARY ?") + (locked ? " FOR SHARE" : "");
        var args = new java.util.ArrayList<Object>(List.of(subject.actor(), localNow, localNow, Long.toString(subject.actor())));
        if (taskId != null) args.add(taskId);
        return jdbc.query("""
            SELECT t.ID_, t.PROC_DEF_ID_, ra.id, ra.end_time
            FROM ACT_RU_TASK t
            JOIN ACT_RU_IDENTITYLINK link ON link.TASK_ID_=t.ID_ AND BINARY link.TYPE_=BINARY 'candidate'
              AND link.USER_ID_ IS NULL
            JOIN role_assignment ra ON BINARY link.GROUP_ID_=BINARY CONCAT('platform-role:',ra.role_id)
            JOIN role r ON r.id=ra.role_id
            WHERE BINARY ra.principal_type=BINARY 'USER' AND ra.principal_id=?
              AND BINARY ra.scope_type=BINARY 'PLATFORM' AND ra.scope_id IS NULL AND ra.tenant_id IS NULL
              AND BINARY ra.status=BINARY 'ACTIVE' AND ra.start_time<=? AND (ra.end_time IS NULL OR ra.end_time>?)
              AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM' AND r.enabled=TRUE
              AND t.TENANT_ID_ IS NULL AND t.ASSIGNEE_ IS NULL AND t.SUSPENSION_STATE_=1
              AND t.OWNER_ IS NOT NULL AND BINARY t.OWNER_<>BINARY ?
            """ + suffix, (rs, row) -> {
                var end = rs.getObject(4, LocalDateTime.class);
                return new Candidate(rs.getString(1), rs.getString(2), rs.getLong(3),
                    end == null ? null : end.atZone(storedTimeZone).toInstant());
            }, args.toArray())
            .stream().filter(candidate -> definitions.contains(candidate.definitionId())).distinct().toList();
    }

    PolicyModel.Grant candidateGrant(WorkflowScopeAuthority.Subject subject, String action,
                                     Candidate candidate, Instant now, Instant expires) {
        String source = "workflow-role-candidate:" + candidate.taskId() + ":" + candidate.assignmentId();
        return new PolicyModel.Grant(source, source, Long.toString(subject.actor()), subject.scope(), action, RESOURCE,
            new PolicyModel.All(List.of(
                equal("processDefinitionId", new PolicyModel.Text(candidate.definitionId())),
                equal("taskId", new PolicyModel.Text(candidate.taskId())),
                equal("unassigned", new PolicyModel.Flag(true)),
                equal("suspended", new PolicyModel.Flag(false)))), now, candidate.expiresBy(expires),
            new PolicyModel.SourceAuthorization(source, subject.scope(), action, RESOURCE, List.of()));
    }

    boolean maySeeEndedTask(JdbcTemplate jdbc, WorkflowScopeAuthority.Subject subject,
                            List<String> definitions, String action, String taskId, Instant now,
                            com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release) {
        if (definitions.isEmpty()) return false;
        var history = jdbc.query("""
            SELECT PROC_DEF_ID_, OWNER_, ASSIGNEE_
            FROM ACT_HI_TASKINST
            WHERE BINARY ID_=BINARY ? AND TENANT_ID_ <=> ? AND END_TIME_ IS NOT NULL
            FOR SHARE
            """, (rs, row) -> new EndedTask(rs.getString(1), rs.getString(2), rs.getString(3)),
            taskId, subject.engineTenant());
        if (history.size() != 1 || !definitions.contains(history.getFirst().definition())) return false;
        var task = history.getFirst();
        String actor = Long.toString(subject.actor());
        var deadline = now.plusSeconds(5);
        List<PolicyModel.Grant> grants;
        boolean shared = task.owner() != null;
        if (shared) {
            if (subject.tenant() != null || actor.equals(task.owner())) return false;
            grants = endedCandidates(jdbc, subject, taskId, task.definition(), now).stream()
                .map(candidate -> candidateGrant(subject, action, candidate, now, deadline)).toList();
        } else {
            if (!actor.equals(task.assignee())) return false;
            grants = List.of(grant(subject, action, task.definition(), taskId, now, deadline));
        }
        if (grants.isEmpty()) return false;
        var facts = new HashMap<PolicyModel.Attribute, PolicyModel.Value>();
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"), new PolicyModel.Text(actor));
        facts.put(resource("taskId"), new PolicyModel.Text(taskId));
        facts.put(resource("processDefinitionId"), new PolicyModel.Text(task.definition()));
        facts.put(resource("unassigned"), new PolicyModel.Flag(shared));
        facts.put(resource("suspended"), new PolicyModel.Flag(false));
        if (!shared) facts.put(resource("assigneeId"), new PolicyModel.Text(actor));
        var request = new PolicyModel.Request(actor, subject.scope(), subject.scope(), action, RESOURCE, true, facts, now);
        var decision = new com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint().evaluate(
            request, grants, release.policies(), release.platformConstraints(), Set.of());
        return decision.outcome() == PolicyModel.Outcome.ALLOW && decision.obligations().isEmpty();
    }

    private List<Candidate> endedCandidates(JdbcTemplate jdbc, WorkflowScopeAuthority.Subject subject,
                                            String taskId, String definition, Instant now) {
        var localNow = LocalDateTime.ofInstant(now, storedTimeZone);
        return jdbc.query("""
            SELECT ra.id, ra.end_time
            FROM ACT_HI_TASKINST t
            JOIN ACT_HI_IDENTITYLINK link ON link.TASK_ID_=t.ID_ AND link.PROC_DEF_ID_=t.PROC_DEF_ID_
              AND link.TENANT_ID_ IS NULL AND BINARY link.TYPE_=BINARY 'candidate'
              AND link.USER_ID_ IS NULL AND BINARY link.OPERATION_TYPE_=BINARY 'add'
            JOIN role_assignment ra ON BINARY link.GROUP_ID_=BINARY CONCAT('platform-role:',ra.role_id)
            JOIN role r ON r.id=ra.role_id
            WHERE BINARY t.ID_=BINARY ? AND t.TENANT_ID_ IS NULL AND link.TIMESTAMP_<=t.END_TIME_
              AND BINARY ra.principal_type=BINARY 'USER' AND ra.principal_id=?
              AND BINARY ra.scope_type=BINARY 'PLATFORM' AND ra.scope_id IS NULL AND ra.tenant_id IS NULL
              AND BINARY ra.status=BINARY 'ACTIVE' AND ra.start_time<=t.END_TIME_
              AND ra.start_time<=? AND (ra.end_time IS NULL OR ra.end_time>?)
              AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM' AND r.enabled=TRUE
              AND NOT EXISTS (
                SELECT 1 FROM ACT_HI_IDENTITYLINK removed WHERE removed.TASK_ID_=t.ID_
                  AND BINARY removed.GROUP_ID_=BINARY link.GROUP_ID_
                  AND BINARY removed.TYPE_=BINARY 'candidate' AND BINARY removed.OPERATION_TYPE_=BINARY 'delete'
                  AND removed.TIMESTAMP_ BETWEEN link.TIMESTAMP_ AND t.END_TIME_
              )
            FOR SHARE
            """, (rs, row) -> {
                var end = rs.getObject(2, LocalDateTime.class);
                return new Candidate(taskId, definition, rs.getLong(1),
                    end == null ? null : end.atZone(storedTimeZone).toInstant());
            }, taskId, subject.actor(), localNow, localNow).stream().distinct().toList();
    }

    private record EndedTask(String definition, String owner, String assignee) {}

    private static PolicyModel.Attribute resource(String name) {
        return new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, name);
    }

    private static PolicyModel.Equal equal(String name, PolicyModel.Value value) {
        return new PolicyModel.Equal(resource(name), value);
    }
}
