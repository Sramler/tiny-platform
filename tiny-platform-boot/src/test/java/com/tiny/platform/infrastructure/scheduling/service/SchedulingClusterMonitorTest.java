package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SchedulingClusterMonitorTest {
    @AfterEach
    void clearScope() {
        TenantContext.clear();
    }

    @Test
    void missingScopeCannotInspectInfrastructure() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        assertThatThrownBy(() -> new SchedulingClusterMonitor(jdbc, 20).snapshot("ChainScheduler"))
                .hasMessageContaining("PLATFORM");
        verifyNoInteractions(jdbc);
    }

    @Test
    void tenantCannotInspectInfrastructureEvenWithClusterPermission() {
        TenantContext.setActiveTenantId(3L);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        assertThatThrownBy(() -> new SchedulingClusterMonitor(jdbc, 20).snapshot("ChainScheduler"))
                .hasMessageContaining("PLATFORM");
        verifyNoInteractions(jdbc);
    }
}
