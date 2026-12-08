package com.tiny.platform.workflow.camunda7;

import com.tiny.platform.workflow.api.WorkflowTaskDecisionSource;
import com.tiny.platform.workflow.api.WorkflowTaskPage;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTaskDecisionResolverTest {

    private static WorkflowTaskDecisionSource source(String key, List<String> decisions) {
        return new WorkflowTaskDecisionSource() {
            @Override public String processDefinitionKey() { return key; }
            @Override public List<String> allowedDecisions() { return decisions; }
        };
    }

    private static WorkflowTaskPage.Item item(String processDefinitionKey) {
        return new WorkflowTaskPage.Item("task-1", "任务", null, null, null, 50, "instance-1", null,
            Set.of("view"), processDefinitionKey, List.of());
    }

    @Test void declaredDecisionsApplyAndUndeclaredProcessesKeepTheDefault() {
        var resolver = new WorkflowTaskDecisionResolver(List.of(source("custom", List.of("SIGN", "REJECT_SIGN"))));

        assertThat(resolver.decisions("custom")).containsExactly("SIGN", "REJECT_SIGN");
        assertThat(resolver.decisions("tiny_demo_usage_approval")).containsExactly("APPROVE", "RETURN");
        assertThat(resolver.decisions("")).containsExactly("APPROVE", "RETURN");
        assertThat(resolver.decisions(null)).containsExactly("APPROVE", "RETURN");
    }

    @Test void applyFillsOnlyRowsThatCarryNoDecision() {
        var resolver = new WorkflowTaskDecisionResolver(List.of(source("custom", List.of("SIGN"))));
        var page = new WorkflowTaskPage(List.of(item("custom"), item("other"),
            item("custom").withAllowedDecisions(List.of("KEEP"))), 3, 0, 10);

        var filled = resolver.apply(page);

        assertThat(filled.content()).extracting(WorkflowTaskPage.Item::allowedDecisions)
            .containsExactly(List.of("SIGN"), List.of("APPROVE", "RETURN"), List.of("KEEP"));
        assertThat(filled.totalElements()).isEqualTo(3);
        assertThat(filled.size()).isEqualTo(10);
    }

    @Test void rejectsDeclarationsThatCannotBeResolved() {
        assertThatThrownBy(() -> new WorkflowTaskDecisionResolver(List.of(source(" ", List.of("APPROVE")))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("process definition key");
        assertThatThrownBy(() -> new WorkflowTaskDecisionResolver(List.of(source("custom", List.of()))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("declares no decision");
        assertThatThrownBy(() -> new WorkflowTaskDecisionResolver(List.of(source("custom", List.of(" ")))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("non-blank");
        assertThatThrownBy(() -> new WorkflowTaskDecisionResolver(
            List.of(source("custom", List.of("A")), source("custom", List.of("B")))))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Duplicate");
    }
}
