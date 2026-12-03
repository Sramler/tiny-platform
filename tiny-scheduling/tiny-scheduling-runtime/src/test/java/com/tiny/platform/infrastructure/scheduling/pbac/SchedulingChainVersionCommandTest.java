package com.tiny.platform.infrastructure.scheduling.pbac;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.*;
class SchedulingChainVersionCommandTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private ObjectNode command(){return (ObjectNode)mapper.readTree("""
        {"commandId":"00000000-0000-4000-8000-000000000001","expectedChainRevision":"9007199254740993","graph":{
        "definition":{"editor":"diagram-js","controlFlow":{"version":1,"start":{"x":0,"y":0},"end":null,"edges":[]}},"nodes":[],"edges":[]}}
        """);}
    private ObjectNode graph(ObjectNode command){return (ObjectNode)command.get("graph");}
    private ObjectNode node(){return (ObjectNode)mapper.readTree("""
        {"nodeCode":"task","nodeType":"TASK","taskId":"9007199254740993","childVersionId":null,"name":"Task","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null}
        """);}
    @Test void acceptsCompleteDraftAndLosslessReferenceAndRevision(){var command=command();((tools.jackson.databind.node.ArrayNode)graph(command).get("nodes")).add(node());var value=SchedulingChainVersionCommand.parse("create",command);assertThat(value.expectedChainRevision()).isEqualTo("9007199254740993");assertThat(value.graph().nodes().getFirst().taskId()).isEqualTo("9007199254740993");}
    @Test void rejectsPartialStatusAndIdentityInjection(){for(String key:new String[]{"status","tenantId","createdBy","id","definition","graphNodes"}){var input=command();input.put(key,"ACTIVE");assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}var input=command();graph(input).remove("edges");assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}
    @Test void publishRequiresExplicitEndAndExecutablePath(){var input=command();input.put("expectedRevision","0");assertThatThrownBy(()->SchedulingChainVersionCommand.parse("publish",input)).isInstanceOf(RuntimeException.class);var flow=(ObjectNode)graph(input).get("definition").get("controlFlow");flow.set("end",mapper.readTree("{\"x\":100,\"y\":100}"));((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node());flow.set("edges",mapper.readTree("[{\"fromNodeCode\":\"__chain_start__\",\"toNodeCode\":\"task\"},{\"fromNodeCode\":\"task\",\"toNodeCode\":\"__chain_end__\"}]"));assertThat(SchedulingChainVersionCommand.parse("publish",input).graph().nodes()).hasSize(1);}
    @Test void rejectsActorFieldsAndAmbiguousNodeReferences(){for(String key:new String[]{"id","tenantId","createdBy","workerId"}){var input=command();var node=node();node.put(key,"7");((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}var input=command();var node=node();node.put("childVersionId","9");((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}
    @Test void rejectsStringifiedJsonAndUnsafeNumbers(){var input=command();var node=node();node.put("overrideParams","{}");((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);node.set("overrideParams",mapper.createObjectNode());node.put("taskId",9007199254740993L);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}
    @Test void reservedAndCollidingCodesNeverBecomeExecutableNodes(){for(String code:new String[]{"__chain_start__","__CHAIN_END__","task/other"," task"}){var input=command();var node=node();node.put("nodeCode",code);((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}var input=command();var nodes=(tools.jackson.databind.node.ArrayNode)graph(input).get("nodes");nodes.add(node());var collision=node();collision.put("nodeCode","TASK");nodes.add(collision);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class);}
    @Test void archivalAndDeletionCannotCarryGraphOrStatus(){for(String verb:new String[]{"archive","delete"}){var input=command();input.put("expectedRevision","0");assertThatThrownBy(()->SchedulingChainVersionCommand.parse(verb,input)).isInstanceOf(IllegalArgumentException.class);input.remove("graph");assertThat(SchedulingChainVersionCommand.parse(verb,input).graph()).isNull();input.put("expectedRevision","01");assertThatThrownBy(()->SchedulingChainVersionCommand.parse(verb,input)).isInstanceOf(IllegalArgumentException.class);}}
    private ObjectNode gatewayCommand(){
        var input=command();input.put("expectedRevision","0");var graph=graph(input);var nodes=(tools.jackson.databind.node.ArrayNode)graph.get("nodes");
        for(String code:new String[]{"source","yes","no"}){var node=node();node.put("nodeCode",code);nodes.add(node);}
        var gateway=node();gateway.put("nodeCode","gate");gateway.put("nodeType","GATEWAY");gateway.putNull("taskId");
        gateway.set("controlConfig",mapper.readTree("""
            {"defaultTarget":"no","branches":[{"target":"yes","priority":1,"status":"SUCCESS","path":["approved"],"operator":"EQ","value":true}]}
            """));nodes.add(gateway);
        var flow=(ObjectNode)graph.get("definition").get("controlFlow");flow.set("end",mapper.readTree("{\"x\":100,\"y\":100}"));
        var control=mapper.createArrayNode();for(String[] link:new String[][]{{"__chain_start__","source"},{"yes","__chain_end__"},{"no","__chain_end__"}})control.add(mapper.createObjectNode().put("fromNodeCode",link[0]).put("toNodeCode",link[1]));flow.set("edges",control);
        var edges=(tools.jackson.databind.node.ArrayNode)graph.get("edges");for(String[] link:new String[][]{{"source","gate"},{"gate","yes"},{"gate","no"}})edges.add(mapper.createObjectNode().put("fromNodeCode",link[0]).put("toNodeCode",link[1]).putNull("condition"));
        return input;
    }
    @Test void gatewayPublishRequiresExactRoutesAndSupportedTypedConditions(){
        var input=gatewayCommand();assertThat(SchedulingChainVersionCommand.parse("publish",input).graph().nodes()).hasSize(4);
        var config=(ObjectNode)graph(input).get("nodes").get(3).get("controlConfig");config.put("defaultTarget","missing");var missing=input;assertThatThrownBy(()->SchedulingChainVersionCommand.parse("publish",missing)).isInstanceOf(IllegalArgumentException.class);
        input=gatewayCommand();var branch=(ObjectNode)graph(input).get("nodes").get(3).get("controlConfig").get("branches").get(0);branch.put("expression","approve()");var injected=input;assertThatThrownBy(()->SchedulingChainVersionCommand.parse("publish",injected)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void publishedTaskEdgesCannotClaimAnIgnoredCondition(){var input=gatewayCommand();((ObjectNode)graph(input).get("edges").get(0)).set("condition",mapper.createObjectNode());assertThat(SchedulingChainVersionCommand.parse("update",input).graph()).isNotNull();assertThatThrownBy(()->SchedulingChainVersionCommand.parse("publish",input)).isInstanceOf(IllegalArgumentException.class);}
    @Test void typedInputStillEnforcesJsonDepthBeforeCanonicalization(){var input=command();var node=node();var nested=mapper.createObjectNode();var cursor=nested;for(int depth=0;depth<33;depth++){var child=mapper.createObjectNode();cursor.set("nested",child);cursor=child;}node.set("overrideParams",nested);((tools.jackson.databind.node.ArrayNode)graph(input).get("nodes")).add(node);assertThatThrownBy(()->SchedulingChainVersionCommand.parse("create",input)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("complexity budget");}
}
