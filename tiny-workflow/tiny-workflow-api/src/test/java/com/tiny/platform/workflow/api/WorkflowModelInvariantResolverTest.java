package com.tiny.platform.workflow.api;

import java.util.Collections;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowModelInvariantResolverTest {

    private static WorkflowModelInvariantSource source(String key, List<String> errors) {
        return new WorkflowModelInvariantSource() {
            @Override public String processDefinitionKey() { return key; }
            @Override public List<String> validate(Document bpmn) { return errors; }
        };
    }

    @Test void declaredSkeletonAppliesAndUndeclaredProcessesKeepGenericResult() {
        var resolver = new WorkflowModelInvariantResolver(List.of(source("custom", List.of("BROKEN"))));

        assertThat(resolver.declares("custom")).isTrue();
        assertThat(resolver.declares("other")).isFalse();
        assertThat(resolver.validate("custom", document())).containsExactly("BROKEN");
        assertThat(resolver.validate("other", document())).isEmpty();
        assertThat(resolver.validate(null, document())).isEmpty();
        assertThat(resolver.validate("custom", null)).isEmpty();
    }

    @Test void nullDeclarationResultIsTreatedAsNoError() {
        var resolver = new WorkflowModelInvariantResolver(List.of(source("custom", null)));

        assertThat(resolver.validate("custom", document())).isEmpty();
    }

    @Test void rejectsDeclarationsThatCannotBeResolved() {
        assertThatThrownBy(() -> new WorkflowModelInvariantResolver(List.of(source(" ", List.of()))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("process definition key");
        assertThatThrownBy(() -> new WorkflowModelInvariantResolver(Collections.singletonList(null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("must not be null");
        assertThatThrownBy(() -> new WorkflowModelInvariantResolver(
            List.of(source("custom", List.of()), source("custom", List.of()))))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Duplicate");
    }

    private static Document document() {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newDocumentBuilder().newDocument();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
