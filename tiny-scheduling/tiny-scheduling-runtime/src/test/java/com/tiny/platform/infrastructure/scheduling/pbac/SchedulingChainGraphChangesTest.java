package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
class SchedulingChainGraphChangesTest {
    private final ObjectMapper json=new ObjectMapper();
    private SchedulingChainGraph graph(String name,String condition,int x){return SchedulingChainGraph.parse(json.readTree("""
        {"definition":{"editor":"diagram-js","controlFlow":{"version":1,"start":{"x":%s,"y":0},"end":{"x":100,"y":0},"edges":[{"fromNodeCode":"__chain_start__","toNodeCode":"a"},{"fromNodeCode":"b","toNodeCode":"__chain_end__"}]}},
        "nodes":[{"nodeCode":"a","nodeType":"TASK","taskId":"9007199254740993","childVersionId":null,"name":"%s","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null},{"nodeCode":"b","nodeType":"TASK","taskId":"2","childVersionId":null,"name":"B","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null}],
        "edges":[{"fromNodeCode":"a","toNodeCode":"b","condition":%s}]}
        """.formatted(x,name,condition)),false);}
    @Test void unchangedGraphRequiresNoChildMutation(){var graph=graph("A","null",0);var plan=SchedulingChainGraphChanges.between(graph,graph);assertThat(plan.nodes()).isEmpty();assertThat(plan.edges()).isEmpty();assertThat(plan.actions(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),false,"publish")).containsExactly("scheduling:chain-version:publish");}
    @Test void editsPreserveStableNodeAndEdgeIdentity(){var plan=SchedulingChainGraphChanges.between(graph("A","null",0),graph("Edited","{}",0));assertThat(plan.nodes()).singleElement().satisfies(change->{assertThat(change.code()).isEqualTo("a");assertThat(change.verb()).isEqualTo("update");assertThat(change.proposed().taskId()).isEqualTo("9007199254740993");});assertThat(plan.edges()).singleElement().satisfies(change->assertThat(change.verb()).isEqualTo("update"));assertThat(plan.actions(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),true,"update")).containsExactlyInAnyOrder("platform:scheduling:chain-version:update","platform:scheduling:chain-node:update","platform:scheduling:chain-edge:update");}
    @Test void boundaryCoordinatesAreAnAuthorizedNodeMutation(){var plan=SchedulingChainGraphChanges.between(graph("A","null",0),graph("A","null",10));assertThat(plan.nodes()).singleElement().satisfies(change->{assertThat(change.code()).isEqualTo("__chain_start__");assertThat(change.verb()).isEqualTo("update");assertThat(change.proposed().nodeType()).isEqualTo("START");});assertThat(plan.edges()).isEmpty();}
    @Test void creationAndRemovalIncludeControlEdgesAndBoundaries(){var graph=graph("A","null",0);var create=SchedulingChainGraphChanges.between(null,graph);assertThat(create.nodes()).hasSize(4).allSatisfy(change->assertThat(change.verb()).isEqualTo("create"));assertThat(create.edges()).hasSize(3).allSatisfy(change->assertThat(change.verb()).isEqualTo("create"));var remove=SchedulingChainGraphChanges.between(graph,null);assertThat(remove.nodes()).hasSize(4).allSatisfy(change->assertThat(change.verb()).isEqualTo("delete"));assertThat(remove.edges()).hasSize(3).allSatisfy(change->assertThat(change.verb()).isEqualTo("delete"));}
}
