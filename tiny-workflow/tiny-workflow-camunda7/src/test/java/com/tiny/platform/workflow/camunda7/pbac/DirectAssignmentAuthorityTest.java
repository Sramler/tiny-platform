package com.tiny.platform.workflow.camunda7.pbac;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DirectAssignmentAuthorityTest {
    private static final String ACTION = "workflow:task:complete";
    private static final String RESOURCE = "workflow-task";
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final PolicyModel.Scope SCOPE = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");

    @Test
    void directAssignmentOnlyAllowsTheActiveTaskForItsAssigneeAndKeepsExplicitDenials() {
        var authority = new DirectAssignmentAuthority(List.of());
        var source = authority.grant(new WorkflowScopeAuthority.Subject(7, null, SCOPE),
            ACTION, "definition", "task", NOW, NOW.plusSeconds(5));
        var pdp = new PolicyDecisionPoint();
        var deny = new PolicyModel.Policy("deny", SCOPE, ACTION, RESOURCE,
            PolicyModel.Effect.DENY, new PolicyModel.Constant(true), Set.of());

        var allowed = request("task", "7", "definition", false);
        assertEquals(PolicyModel.Outcome.ALLOW, pdp.evaluate(allowed, List.of(source), List.of(), List.of(), Set.of()).outcome());
        assertEquals(PolicyModel.Outcome.DENY, pdp.evaluate(allowed, List.of(source), List.of(deny), List.of(), Set.of()).outcome());

        for (var denied : List.of(request("other-task", "7", "definition", false),
                request("task", "8", "definition", false), request("task", "7", "other-definition", false),
                request("task", "7", "definition", true))) {
            assertEquals(PolicyModel.Outcome.NOT_APPLICABLE, pdp.evaluate(denied, List.of(source), List.of(), List.of(), Set.of()).outcome());
        }
    }

    @Test
    void candidateSourceMatchesOnlyItsUnassignedTaskAndExpiresWithMembership() {
        var authority = new DirectAssignmentAuthority(List.of());
        var member = new WorkflowScopeAuthority.Subject(7, null, SCOPE);
        var roleCandidate = new DirectAssignmentAuthority.Candidate("shared", "definition", 17, NOW.plusSeconds(2));
        var grant = authority.candidateGrant(member, ACTION, roleCandidate, NOW, NOW.plusSeconds(5));
        var pdp = new PolicyDecisionPoint();
        var facts = Map.<PolicyModel.Attribute, PolicyModel.Value>of(
            resource("taskId"), new PolicyModel.Text("shared"),
            resource("processDefinitionId"), new PolicyModel.Text("definition"),
            resource("unassigned"), new PolicyModel.Flag(true),
            resource("suspended"), new PolicyModel.Flag(false));

        var eligible = new PolicyModel.Request("7", SCOPE, SCOPE, ACTION, RESOURCE, true, facts, NOW);
        assertEquals(PolicyModel.Outcome.ALLOW, pdp.evaluate(eligible, List.of(grant), List.of(), List.of(), Set.of()).outcome());
        var expired = new PolicyModel.Request("7", SCOPE, SCOPE, ACTION, RESOURCE, true, facts, NOW.plusSeconds(2));
        assertEquals(PolicyModel.Outcome.NOT_APPLICABLE, pdp.evaluate(expired, List.of(grant), List.of(), List.of(), Set.of()).outcome());
        var nonMember = new PolicyModel.Request("8", SCOPE, SCOPE, ACTION, RESOURCE, true, facts, NOW);
        assertEquals(PolicyModel.Outcome.NOT_APPLICABLE, pdp.evaluate(nonMember, List.of(grant), List.of(), List.of(), Set.of()).outcome());
    }

    private static PolicyModel.Request request(String task, String assignee, String definition, boolean suspended) {
        return new PolicyModel.Request("7", SCOPE, SCOPE, ACTION, RESOURCE, true, Map.of(
            resource("taskId"), new PolicyModel.Text(task),
            resource("assigneeId"), new PolicyModel.Text(assignee),
            resource("unassigned"), new PolicyModel.Flag(false),
            resource("processDefinitionId"), new PolicyModel.Text(definition),
            resource("suspended"), new PolicyModel.Flag(suspended)), NOW);
    }

    private static PolicyModel.Attribute resource(String name) {
        return new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, name);
    }
}
