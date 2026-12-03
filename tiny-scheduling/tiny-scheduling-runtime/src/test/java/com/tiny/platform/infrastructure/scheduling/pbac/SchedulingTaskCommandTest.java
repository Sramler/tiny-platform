package com.tiny.platform.infrastructure.scheduling.pbac;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.*;

class SchedulingTaskCommandTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode command() {
        return (ObjectNode) mapper.readTree("""
            {"commandId":"00000000-0000-4000-8000-000000000001","definition":{
              "code":"test","name":"Test","description":null,"executor":"noop","owner":null,
              "params":"{}","paramSchema":null,"timeoutSec":60,"maxRetry":0,"retryPolicy":null,
              "blockStrategy":"WAIT","routeStrategy":"ROUND","enabled":true,
              "scheduleType":"NONE","autoScheduleEnabled":false,"scheduleConfig":"",
              "scheduleTimezone":"UTC","misfireStrategy":"DO_NOTHING","executionAuthorityUntil":null}}
            """);
    }
    private ObjectNode definition(ObjectNode command) { return (ObjectNode) command.get("definition"); }
    @Test void automaticConsentRequiresExplicitCanonicalDeadline(){
        var body=command();definition(body).put("scheduleType","FIX_RATE");definition(body).put("scheduleConfig","5");definition(body).put("autoScheduleEnabled",true);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->SchedulingTaskCommand.parse("create",body,mapper));
        definition(body).put("executionAuthorityUntil","2026-10-09T00:00:00.000Z");
        assertThat(SchedulingTaskCommand.parse("create",body,mapper).definition().executionAuthorityUntil()).isEqualTo("2026-10-09T00:00:00Z");
        definition(body).put("executionAuthorityUntil","2026-10-09T00:00:00.0000001Z");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->SchedulingTaskCommand.parse("create",body,mapper));
    }
    @Test void acceptsExplicitFullDefinitionAndLargeStringRevision() {
        var create = SchedulingTaskCommand.parse("create",command(),mapper);
        assertThat(create.definition().params()).isEqualTo("{}");
        assertThat(create.expectedRevision()).isNull();
        var update=command();update.put("expectedRevision","9007199254740993");
        assertThat(SchedulingTaskCommand.parse("update",update,mapper).expectedRevision()).isEqualTo(9007199254740993L);
    }
    @Test void rejectsIdentityInjectionAndLegacyDefinitionFields() {
        for (String key : new String[]{"createdBy","tenantId","typeId","concurrencyPolicy","id"}) {
            var input=command();definition(input).put(key,"1");
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
            var envelope=command();envelope.put(key,"1");
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",envelope,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void missingFieldsAndScalarCoercionNeverCreatePartialUpdates() {
        var missing=command();definition(missing).remove("enabled");
        assertThatThrownBy(()->SchedulingTaskCommand.parse("create",missing,mapper)).isInstanceOf(IllegalArgumentException.class);
        for (String key : new String[]{"enabled","autoScheduleEnabled","timeoutSec","maxRetry"}) {
            var input=command();definition(input).put(key,"1");
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void deletionRequiresOnlyCanonicalCommandAndRevision() {
        var input=command();input.remove("definition");input.put("expectedRevision","0");
        assertThat(SchedulingTaskCommand.parse("delete",input,mapper).definition()).isNull();
        for(String value:new String[]{"-1","01","1.0","9223372036854775808"}) {
            input.put("expectedRevision",value);
            assertThatThrownBy(()->SchedulingTaskCommand.parse("delete",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        input.put("expectedRevision",1);
        assertThatThrownBy(()->SchedulingTaskCommand.parse("delete",input,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void disabledSchedulesStillRequireValidConfiguration() {
        for(String config:new String[]{"","0","-1","01","1.5","2147483648"}) {
            var input=command();definition(input).put("scheduleType","FIX_RATE").put("scheduleConfig",config);
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var cron=command();definition(cron).put("scheduleType","CRON").put("scheduleConfig","bad");
        assertThatThrownBy(()->SchedulingTaskCommand.parse("create",cron,mapper)).isInstanceOf(IllegalArgumentException.class);
        var none=command();definition(none).put("autoScheduleEnabled",true);
        assertThatThrownBy(()->SchedulingTaskCommand.parse("create",none,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void jsonMustBeBoundedObjectAndRetryPolicyMustBeExecutable() {
        for(String key:new String[]{"params","paramSchema","retryPolicy"}) {
            var input=command();definition(input).put(key,"[]");
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        for(String retry:new String[]{"{}","{\"delaySec\":0}","{\"delaySec\":\"1\"}","{\"delaySec\":2,\"other\":1}"}) {
            var input=command();definition(input).put("retryPolicy",retry);
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var valid=command();definition(valid).put("retryPolicy","{\"delaySec\":60}");
        assertThat(SchedulingTaskCommand.parse("create",valid,mapper).definition().retryPolicy()).contains("60");
        var huge=command();definition(huge).put("params","{\"text\":\""+"界".repeat(11000)+"\"}");
        assertThatThrownBy(()->SchedulingTaskCommand.parse("create",huge,mapper)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void embeddedJsonRejectsDuplicateKeysTrailingDocumentsAndExcessiveDepth() {
        for(String json:new String[]{"{} {}","{\"x\":1,\"x\":2}","{\"x\":"+"[".repeat(33)+"0"+"]".repeat(33)+"}"}) {
            var input=command();definition(input).put("params",json);
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void rejectsUnrecognizedExecutionAndSchedulingEnums() {
        for(String key:new String[]{"routeStrategy","blockStrategy","scheduleType","misfireStrategy"}) {
            var input=command();definition(input).put(key,"UNSUPPORTED");
            assertThatThrownBy(()->SchedulingTaskCommand.parse("create",input,mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }

}
