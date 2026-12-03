package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingHandlerLogMessagesTest {
    @Test
    void shellTargetIsDescribedAsRemoteSshRatherThanLocalProcess() {
        assertThat(SchedulingHandlerLogMessages.describe("shell:localSshVerification"))
                .contains("SHELL", "SSH 远端介质", "目标配置 ID：localSshVerification")
                .doesNotContain("本地执行");
    }

    @Test
    void otherModesKeepTheirOwnTransportIdentity() {
        assertThat(SchedulingHandlerLogMessages.describe("http:serviceA")).contains("HTTP", "serviceA");
        assertThat(SchedulingHandlerLogMessages.describe("grpc:serviceB")).contains("GRPC", "serviceB");
        assertThat(SchedulingHandlerLogMessages.describe("beanHandler")).contains("beanHandler");
    }
}
