package com.tiny.platform.infrastructure.scheduling.pbac;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.*;

class SchedulingChainCommandTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode command() {
        return (ObjectNode) mapper.readTree("""
            {"commandId":"00000000-0000-4000-8000-000000000001","definition":{
              "code":"chain","name":"Chain","description":null,"enabled":false,
              "cronExpression":null,"cronTimezone":"UTC","fixedRateSeconds":null,
              "executionStrategy":"NEW","misfireStrategy":"DO_NOTHING",
              "failureScheduleStrategy":"CONTINUE","chainParams":"{}",
              "parameterStrategy":"MERGE","batchDateOffset":0,"executionAuthorityUntil":null}}
            """);
    }
    private ObjectNode definition(ObjectNode input) {return (ObjectNode) input.get("definition");}
    @Test void completeDefinitionKeepsRevisionOutsideJavascriptNumberRange() {
        assertThat(SchedulingChainCommand.parse("create",command(),mapper).definition().cronTimezone()).isEqualTo("UTC");
        var update=command();update.put("expectedRevision","9007199254740993");
        assertThat(SchedulingChainCommand.parse("update",update,mapper).expectedRevision()).isEqualTo(9007199254740993L);
    }
    @Test void deniesCallerIdentityAndPartialUpdates() {
        for(String key:new String[]{"tenantId","createdBy","id","revision"}) {
            var input=command();definition(input).put(key,"1");
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
            var envelope=command();envelope.put(key,"1");
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",envelope,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        for(String key:definition(command()).propertyNames()) {
            var input=command();definition(input).remove(key);
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void disabledConfigurationStillRejectsInvalidOrConflictingSchedules() {
        for(String value:new String[]{"", "bad", " 0 0 * * * ?"}) {
            var input=command();definition(input).put("cronExpression",value);
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var conflict=command();definition(conflict).put("cronExpression","0 0 * * * ?").put("fixedRateSeconds",1);
        assertThatThrownBy(()->SchedulingChainCommand.parse("create",conflict,mapper)).isInstanceOf(IllegalArgumentException.class);
        var rate=command();definition(rate).put("fixedRateSeconds",0);
        assertThatThrownBy(()->SchedulingChainCommand.parse("create",rate,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void paramsRejectNonObjectsDuplicateKeysTrailingDocumentsAndDeepNesting() {
        for(String value:new String[]{"[]","{} {}","{\"a\":1,\"a\":2}","{\"a\":"+"[".repeat(33)+"0"+"]".repeat(33)+"}"}) {
            var input=command();definition(input).put("chainParams",value);
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void scalarCoercionAndUnknownStrategiesAreRejected() {
        for(String key:new String[]{"enabled","fixedRateSeconds","batchDateOffset"}) {
            var input=command();definition(input).put(key,"1");
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        for(String key:new String[]{"executionStrategy","misfireStrategy","failureScheduleStrategy","parameterStrategy"}) {
            var input=command();definition(input).put(key,"UNKNOWN");
            assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void deletionRequiresCanonicalRevisionAndUuid() {
        for(String value:new String[]{"-1","01","1.0","9223372036854775808"}) {
            var input=command();input.remove("definition");input.put("expectedRevision",value);
            assertThatThrownBy(()->SchedulingChainCommand.parse("delete",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var input=command();input.put("commandId","1-1-1-1-1");
        assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void utf8BodyBudgetIsEnforcedBeforePersistence() {
        var input=command();definition(input).put("description","界".repeat(11000));
        assertThatThrownBy(()->SchedulingChainCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
}
