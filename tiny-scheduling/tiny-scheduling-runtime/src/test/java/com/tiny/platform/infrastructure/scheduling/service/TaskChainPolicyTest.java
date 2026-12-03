package com.tiny.platform.infrastructure.scheduling.service;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.infrastructure.scheduling.model.*;
import java.time.*;
import static org.assertj.core.api.Assertions.*;
class TaskChainPolicyTest {
    private final ObjectMapper mapper = new ObjectMapper();
    @Test void freezesDateAndMergesExplicitPrecedence() {
        var chain=new SchedulingChain(); chain.setCronTimezone("Asia/Shanghai"); chain.setBatchDateOffset(-1);
        chain.setChainParams("{\"x\":2,\"shared\":true}");
        var run=new SchedulingChainRun();
        TaskChainPolicy.snapshot(chain,run,mapper,Instant.parse("2026-09-11T01:00:00Z"));
        assertThat(run.getBatchDate()).isEqualTo(LocalDate.of(2026,9,10));
        var merged=TaskChainPolicy.object(TaskChainPolicy.nodeParams(run,"{\"x\":1,\"base\":1}","{\"x\":3}",mapper),mapper);
        assertThat(merged).containsEntry("x",3).containsEntry("shared",true).containsEntry("base",1).containsEntry("batchDate","2026-09-10");
        chain.setChainParams("{\"x\":9}");
        assertThat(run.getChainParamsSnapshot()).contains("\"x\":2");
    }
    @Test void noneDoesNotTransmitChainParametersButIncludesBusinessDate() {
        var chain=new SchedulingChain(); chain.setParameterStrategy("NONE"); chain.setChainParams("{\"secret\":1}");
        var run=new SchedulingChainRun(); TaskChainPolicy.snapshot(chain,run,mapper,Instant.EPOCH);
        assertThat(TaskChainPolicy.object(run.getChainParamsSnapshot(),mapper)).containsKey("batchDate").doesNotContainKey("secret");
    }
    @Test void rejectsNonObjectParameters() {
        assertThatThrownBy(()->TaskChainPolicy.object("[]",mapper)).isInstanceOf(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class);
    }
    @Test void todayUsesNaturalDateInConfiguredTimezoneNotBusinessDate() {
        var chain=new SchedulingChain(); chain.setCronTimezone("Asia/Shanghai");
        var run=new SchedulingChainRun(); run.setBatchDate(LocalDate.of(2000,1,1));
        run.setCreatedAt(LocalDateTime.ofInstant(Instant.parse("2026-09-10T17:00:00Z"),ZoneId.systemDefault()));
        assertThat(TaskChainPolicy.isToday(run,chain,Instant.parse("2026-09-11T02:00:00Z"))).isTrue();
        assertThat(TaskChainPolicy.isToday(run,chain,Instant.parse("2026-09-11T17:00:00Z"))).isFalse();
    }
}
