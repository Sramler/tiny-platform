package com.tiny.platform.workflow.camunda7;

import com.tiny.platform.workflow.camunda7.pbac.WorkflowProcessStartExecutor;
import com.tiny.platform.workflow.api.WorkflowProcessStart;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CamundaProcessEngineServiceTest {
    @Test void processStartDelegatesToFinalPbacBoundary() {
        var executor=mock(WorkflowProcessStartExecutor.class);
        var service=new CamundaProcessEngineService();
        ReflectionTestUtils.setField(service,"processStartExecutor",executor);
        Function<WorkflowProcessStart,String> operation=command->command.start(java.util.Map.of());
        when(executor.execute("process-key",operation)).thenReturn("instance-1");
        assertThat(service.executeProcessStart("process-key",operation)).isEqualTo("instance-1");
        verify(executor).execute("process-key",operation);
    }
}
