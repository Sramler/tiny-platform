package com.tiny.platform.scheduling.starter;

import com.tiny.platform.infrastructure.scheduling.executor.transport.SshPreSubmitException;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class SshJobHandlerFactoryTest {
    @TempDir Path temporaryDirectory;

    @Test
    void registersGenericShellHandlerWithoutConnectingAndFailsBeforeSubmissionWhenMediumIsAbsent() {
        SshJobProperties props = new SshJobProperties();
        props.setEnabled(true);
        SshJobProperties.Target target = new SshJobProperties.Target();
        target.setConnectionFile(Path.of("/private/tmp", "missing-tiny-ssh-test-connection.properties").toString());
        target.setCommand("tiny-job-verify-transport");
        target.setScopes(List.of("PLATFORM"));
        props.setTargets(Map.of("verify", target));
        var factory = new SshJobHandlerFactory(props, mock(ObjectProvider.class), mock(ObjectProvider.class));

        JobHandler handler = factory.handlers().get("shell:verify");
        assertThat(handler).isNotNull();
        assertThat(handler.capabilities().mode()).isEqualTo(JobHandler.Mode.SHELL);
        assertThat(handler.allowedScopes()).containsExactly("PLATFORM");
        var context = SchedulingExecutionContext.builder().executionTenantId(null).build();
        var invocation = new JobHandler.Invocation(1L, 1, context, null);
        assertThatThrownBy(() -> handler.submit(invocation, Map.of("batchDate", "2026-09-23")))
                .isInstanceOf(SshPreSubmitException.class);
    }

    @Test
    void rejectsWildcardScopeAndArbitraryCommandAtRegistration() {
        SshJobProperties props = new SshJobProperties();
        props.setEnabled(true);
        SshJobProperties.Target target = new SshJobProperties.Target();
        target.setCommand("/bin/sh -c anything");
        target.setScopes(List.of("*"));
        props.setTargets(Map.of("unsafe", target));
        var factory = new SshJobHandlerFactory(props, mock(ObjectProvider.class), mock(ObjectProvider.class));
        assertThatThrownBy(factory::handlers).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidDeploymentAuthenticationFailsBeforeSubmission() throws Exception {
        Path connection = temporaryDirectory.resolve("connection.properties");
        Files.writeString(connection, "authentication=INVALID\n");
        SshJobProperties props = new SshJobProperties();
        props.setEnabled(true);
        SshJobProperties.Target target = new SshJobProperties.Target();
        target.setConnectionFile(connection.toString());
        target.setCommand("tiny-job-verify-transport");
        target.setScopes(List.of("PLATFORM"));
        props.setTargets(Map.of("verify", target));
        var handler = new SshJobHandlerFactory(props, mock(ObjectProvider.class), mock(ObjectProvider.class))
                .handlers().get("shell:verify");
        var invocation = new JobHandler.Invocation(1L, 1,
                SchedulingExecutionContext.builder().executionTenantId(null).build(), null);
        assertThatThrownBy(() -> handler.submit(invocation, Map.of()))
                .isInstanceOf(SshPreSubmitException.class);
    }

    @Test
    void nullParametersFailValidationRatherThanNullPointerException() {
        SshJobProperties props = new SshJobProperties();
        props.setEnabled(true);
        SshJobProperties.Target target = new SshJobProperties.Target();
        target.setCommand("tiny-job-verify-transport");
        target.setScopes(List.of("PLATFORM"));
        props.setTargets(Map.of("verify", target));
        var handler = new SshJobHandlerFactory(props, mock(ObjectProvider.class), mock(ObjectProvider.class))
                .handlers().get("shell:verify");
        var invocation = new JobHandler.Invocation(1L, 1,
                SchedulingExecutionContext.builder().executionTenantId(null).build(), null);
        assertThatThrownBy(() -> handler.validate(invocation, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不可为空");
    }
}
