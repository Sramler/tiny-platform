package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChainControlFlowValidatorTest {
    @Test void nodeRenameAndDeleteUpdateControlEdgesWithoutChangingOtherBranches() {
        String original = definition("{\"x\":200,\"y\":0}", "[{\"fromNodeCode\":\"__chain_start__\",\"toNodeCode\":\"a\"},{\"fromNodeCode\":\"a\",\"toNodeCode\":\"__chain_end__\"}]");
        String renamed = ChainControlFlowValidator.rewriteNode(original, "a", "b", mapper);
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(renamed).at("/controlFlow/edges/0/toNodeCode").asText()).isEqualTo("b");
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(renamed).at("/controlFlow/edges/1/fromNodeCode").asText()).isEqualTo("b");
        String deleted = ChainControlFlowValidator.rewriteNode(renamed, "b", null, mapper);
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(deleted).at("/controlFlow/edges").size()).isZero();
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(deleted).at("/controlFlow/end/x").asInt()).isEqualTo(200);
    }
    private final ObjectMapper mapper = new ObjectMapper();
    private String definition(String end, String edges) {
        return "{\"controlFlow\":{\"version\":1,\"start\":{\"x\":0,\"y\":0},\"end\":" + end + ",\"edges\":" + edges + "}}";
    }

    @Test void incompleteDraftIsAllowedButCannotPublish() {
        String draft = definition("null", "[]");
        assertThatCode(() -> ChainControlFlowValidator.validate(draft, List.of(), List.of(), false, mapper)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ChainControlFlowValidator.validate(draft, List.of(), List.of(), true, mapper)).hasMessageContaining("结束节点");
    }

    @Test void forkJoinPublishesAndRemovingAnEntryIsRejected() {
        String edges = "[{\"fromNodeCode\":\"__chain_start__\",\"toNodeCode\":\"a\"},{\"fromNodeCode\":\"d\",\"toNodeCode\":\"__chain_end__\"}]";
        var tasks = List.of("a", "b", "c", "d");
        var links = List.of(new ChainControlFlowValidator.Link("a", "b"), new ChainControlFlowValidator.Link("a", "c"),
                new ChainControlFlowValidator.Link("b", "d"), new ChainControlFlowValidator.Link("c", "d"));
        assertThatCode(() -> ChainControlFlowValidator.validate(definition("{\"x\":800,\"y\":0}", edges), tasks, links, true, mapper)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ChainControlFlowValidator.validate(definition("{\"x\":800,\"y\":0}", "[]"), tasks, links, true, mapper)).hasMessageContaining("有效路径");
    }

    @Test void invalidLinksCyclesAndReservedTaskCodesAreRejectedInDrafts() {
        String flow = definition("{\"x\":800,\"y\":0}", "[]");
        assertThatThrownBy(() -> ChainControlFlowValidator.validate(flow, List.of("a", "b"),
                List.of(new ChainControlFlowValidator.Link("a", "b"), new ChainControlFlowValidator.Link("b", "a")), false, mapper)).hasMessageContaining("环路");
        assertThatThrownBy(() -> ChainControlFlowValidator.validate(flow, List.of("__chain_start__"), List.of(), false, mapper)).hasMessageContaining("冲突");
        assertThatThrownBy(() -> ChainControlFlowValidator.validate(flow, List.of("a"),
                List.of(new ChainControlFlowValidator.Link("missing", "a")), false, mapper)).hasMessageContaining("无效");
    }

    @Test void existingDefinitionsRemainCompatible() {
        assertThatCode(() -> ChainControlFlowValidator.validate("{}", List.of("a"), List.of(), true, mapper)).doesNotThrowAnyException();
    }
}
