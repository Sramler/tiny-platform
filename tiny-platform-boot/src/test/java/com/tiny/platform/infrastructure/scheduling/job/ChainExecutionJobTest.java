package com.tiny.platform.infrastructure.scheduling.job;

import com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingChainExecutionPort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.SchedulerContext;
import org.quartz.JobExecutionContext;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChainExecutionJobTest {

    @Test
    void executeShouldRestoreExecutionContextFromJobDataMap() throws Exception {
        SchedulingChainExecutionPort schedulingService = mock(SchedulingChainExecutionPort.class);
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.getBean(SchedulingChainExecutionPort.class)).thenReturn(schedulingService);

        SchedulerContext schedulerContext = new SchedulerContext();
        schedulerContext.put("applicationContext", applicationContext);

        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.getContext()).thenReturn(schedulerContext);

        JobDetail jobDetail = mock(JobDetail.class);
        JobDataMap jobDataMap = new JobDataMap(SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .userId("8")
                .username("alice")
                .chainId(10L)
                .chainRunId(77L)
                .chainVersionId(3L)
                .triggerType("MANUAL")
                .build()
                .toMap());
        when(jobDetail.getJobDataMap()).thenReturn(jobDataMap);

        JobExecutionContext quartzContext = mock(JobExecutionContext.class);
        when(quartzContext.getJobDetail()).thenReturn(jobDetail);
        when(quartzContext.getScheduler()).thenReturn(scheduler);

        new ChainExecutionJob().execute(quartzContext);

        ArgumentCaptor<SchedulingExecutionContext> executionContextCaptor =
                ArgumentCaptor.forClass(SchedulingExecutionContext.class);
        verify(schedulingService).executeChain(executionContextCaptor.capture());
        SchedulingExecutionContext executionContext = executionContextCaptor.getValue();
        assertThat(executionContext.getExecutionTenantId()).isEqualTo(88L);
        assertThat(executionContext.getUserId()).isEqualTo("8");
        assertThat(executionContext.getUsername()).isEqualTo("alice");
        assertThat(executionContext.getChainId()).isEqualTo(10L);
        assertThat(executionContext.getChainRunId()).isEqualTo(77L);
        assertThat(executionContext.getChainVersionId()).isEqualTo(3L);
        assertThat(executionContext.getTriggerType()).isEqualTo("MANUAL");
    }
}
