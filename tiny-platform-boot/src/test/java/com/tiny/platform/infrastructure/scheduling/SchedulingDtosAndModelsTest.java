package com.tiny.platform.infrastructure.scheduling;

import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingException;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingAudit;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainEdge;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainNode;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingDtosAndModelsTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final ObjectMapper objectMapper = new ObjectMapper();



    @Test
    void schedulingModelsShouldSerializeRecordTenantIdInsteadOfTenantId() throws Exception {
        SchedulingAudit audit = new SchedulingAudit();
        audit.setId(1L);
        audit.setTenantId(88L);
        audit.setAction("TRIGGER");

        String json = objectMapper.writeValueAsString(audit);

        assertThat(json).contains("\"recordTenantId\":88");
        assertThat(json).doesNotContain("\"tenantId\"");
    }

    @Test
    void schedulingExceptionsFactoryShouldUseExpectedErrorCodes() {
        RuntimeException cause = new RuntimeException("boom");

        SchedulingException notFound = SchedulingExceptions.notFound("chain %s missing", 10);
        SchedulingException validation = SchedulingExceptions.validation("bad %s", "input");
        SchedulingException conflict = SchedulingExceptions.conflict("dup %s", "code");
        SchedulingException forbidden = SchedulingExceptions.operationNotAllowed("deny %s", "op");
        SchedulingException system = SchedulingExceptions.systemError("sys %s", cause, "err");
        SchedulingException direct = new SchedulingException(ErrorCode.INTERNAL_ERROR, "direct", cause);

        assertThat(notFound.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(notFound).hasMessage("chain 10 missing");
        assertThat(validation.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(validation).hasMessage("bad input");
        assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_CONFLICT);
        assertThat(conflict).hasMessage("dup code");
        assertThat(forbidden.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(forbidden).hasMessage("deny op");
        assertThat(system.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(system).hasMessage("sys err");
        assertThat(system.getCause()).isSameAs(cause);
        assertThat(direct.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(direct).hasMessage("direct");
        assertThat(direct.getCause()).isSameAs(cause);
    }

    @Test
    void chainModelsShouldExposeFieldsAndInitializeCreateTime() {
        SchedulingChainEdge edge = new SchedulingChainEdge();
        edge.setId(50L);
        edge.setChainVersionId(51L);
        edge.setFromNodeCode("extract");
        edge.setToNodeCode("merge");
        edge.setCondition("{\"all\":true}");
        ReflectionTestUtils.invokeMethod(edge, "onCreate");

        SchedulingChainNode chainTask = new SchedulingChainNode();
        chainTask.setId(60L);
        chainTask.setChainVersionId(61L);
        chainTask.setNodeCode("merge");
        chainTask.setTaskId(62L);
        chainTask.setName("Merge");
        chainTask.setOverrideParams("{\"b\":2}");
        chainTask.setTimeoutSec(120);
        chainTask.setMaxRetry(3);
        chainTask.setParallelGroup("group-a");
        chainTask.setMeta("{\"debug\":true}");
        ReflectionTestUtils.invokeMethod(chainTask, "onCreate");

        assertThat(edge.getId()).isEqualTo(50L);
        assertThat(edge.getChainVersionId()).isEqualTo(51L);
        assertThat(edge.getFromNodeCode()).isEqualTo("extract");
        assertThat(edge.getToNodeCode()).isEqualTo("merge");
        assertThat(edge.getCondition()).isEqualTo("{\"all\":true}");
        assertThat(edge.getCreatedAt()).isBeforeOrEqualTo(LocalDateTime.now());

        assertThat(chainTask.getId()).isEqualTo(60L);
        assertThat(chainTask.getChainVersionId()).isEqualTo(61L);
        assertThat(chainTask.getNodeCode()).isEqualTo("merge");
        assertThat(chainTask.getTaskId()).isEqualTo(62L);
        assertThat(chainTask.getName()).isEqualTo("Merge");
        assertThat(chainTask.getOverrideParams()).isEqualTo("{\"b\":2}");
        assertThat(chainTask.getTimeoutSec()).isEqualTo(120);
        assertThat(chainTask.getMaxRetry()).isEqualTo(3);
        assertThat(chainTask.getParallelGroup()).isEqualTo("group-a");
        assertThat(chainTask.getMeta()).isEqualTo("{\"debug\":true}");
        assertThat(chainTask.getCreatedAt()).isBeforeOrEqualTo(LocalDateTime.now());
    }
}
