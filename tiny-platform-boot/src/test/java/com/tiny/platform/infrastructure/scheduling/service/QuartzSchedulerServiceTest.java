package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.job.ChainExecutionJob;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.Scheduler;
import org.quartz.SchedulerMetaData;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.springframework.core.env.Environment;

import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuartzSchedulerServiceTest {
    @Test void missingOnlyRecoveryNeverMutatesExistingJobOrTrigger() throws Exception {
        for(boolean jobExists:new boolean[]{true,false}) {
            var scheduler=mock(Scheduler.class);var service=new QuartzSchedulerService(scheduler,mock(Environment.class));
            var chain=new SchedulingChain();chain.setId(42L);chain.setCronExpression("0 0 * * * ?");
            when(scheduler.checkExists(JobKey.jobKey("chain-42","chain-group"))).thenReturn(jobExists);
            when(scheduler.checkExists(TriggerKey.triggerKey("chain-trigger-42","chain-trigger-group"))).thenReturn(!jobExists);
            service.recoverMissingChainJob(chain);
            verify(scheduler,never()).scheduleJob(any(JobDetail.class),any(Trigger.class));
            verify(scheduler,never()).deleteJob(any(JobKey.class));verify(scheduler,never()).unscheduleJob(any(TriggerKey.class));
        }
    }
    @Test void missingOnlyRecoveryConcurrentWinnerIsNeverDeleted() throws Exception {
        var scheduler=mock(Scheduler.class);var service=new QuartzSchedulerService(scheduler,mock(Environment.class));
        var chain=new SchedulingChain();chain.setId(42L);chain.setCronExpression("0 0 * * * ?");
        doThrow(new ObjectAlreadyExistsException("Concurrent recovery")).when(scheduler).scheduleJob(any(JobDetail.class),any(Trigger.class));
        service.recoverMissingChainJob(chain);
        verify(scheduler,never()).deleteJob(any(JobKey.class));verify(scheduler,never()).unscheduleJob(any(TriggerKey.class));
    }
    @Test
    void fixedRateUsesSecondsAndExplicitMisfirePolicy() throws Exception {
        for (String policy : new String[]{"DO_NOTHING", "FIRE_ONCE_NOW"}) {
            Scheduler scheduler=mock(Scheduler.class);
            var service=new QuartzSchedulerService(scheduler,mock(Environment.class));
            SchedulingChain chain=new SchedulingChain(); chain.setId(10L); chain.setFixedRateSeconds(7); chain.setMisfireStrategy(policy);
            service.createOrUpdateChainJob(chain,null,"UTC");
            ArgumentCaptor<Trigger> captured=ArgumentCaptor.forClass(Trigger.class);
            verify(scheduler).scheduleJob(any(JobDetail.class),captured.capture());
            var trigger=(org.quartz.SimpleTrigger)captured.getValue();
            assertThat(trigger.getRepeatInterval()).isEqualTo(7000L);
            assertThat(trigger.getRepeatCount()).isEqualTo(-1);
            assertThat(trigger.getFireTimeAfter(trigger.getStartTime()).getTime()-trigger.getStartTime().getTime()).isEqualTo(7000L);
            assertThat(trigger.getMisfireInstruction()).isEqualTo("DO_NOTHING".equals(policy)
                ? org.quartz.SimpleTrigger.MISFIRE_INSTRUCTION_RESCHEDULE_NEXT_WITH_EXISTING_COUNT
                : org.quartz.SimpleTrigger.MISFIRE_INSTRUCTION_RESCHEDULE_NOW_WITH_EXISTING_REPEAT_COUNT);
        }
    }
    @Test
    void explicitMisfirePoliciesAreInstalledInQuartz() throws Exception {
        for (String policy : new String[]{"DO_NOTHING", "FIRE_ONCE_NOW"}) {
            Scheduler scheduler=mock(Scheduler.class);
            var service=new QuartzSchedulerService(scheduler,mock(Environment.class));
            SchedulingChain chain=new SchedulingChain(); chain.setId(10L); chain.setMisfireStrategy(policy);
            service.createOrUpdateChainJob(chain,"0 0 12 * * ?","UTC");
            ArgumentCaptor<Trigger> trigger=ArgumentCaptor.forClass(Trigger.class);
            verify(scheduler).scheduleJob(any(JobDetail.class),trigger.capture());
            assertThat(trigger.getValue().getMisfireInstruction()).isEqualTo("DO_NOTHING".equals(policy)
                    ? CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING : CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW);
        }
    }

    @Test
    void createOrUpdateChainJobShouldSkipWhenCronIsBlank() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);

        quartzSchedulerService.createOrUpdateChainJob(chain, "   ", null);

        verify(scheduler, never()).checkExists(any(JobKey.class));
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void createOrUpdateChainJobShouldSkipWhenExistingCronDefinitionMatches() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);

        JobKey jobKey = JobKey.jobKey("chain-10", "chain-group");
        TriggerKey triggerKey = TriggerKey.triggerKey("chain-trigger-10", "chain-trigger-group");
        JobDetail existingJob = JobBuilder.newJob(ChainExecutionJob.class)
                .withIdentity(jobKey)
                .usingJobData(new JobDataMap(SchedulingExecutionContext.builder()
                        .chainId(10L)
                        .executionTenantId(88L)
                        .username("Quartz Scheduler")
                        .triggerType("SCHEDULE")
                        .build()
                        .toMap()))
                .storeDurably(true)
                .build();
        CronTrigger existingTrigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKey)
                .forJob(existingJob)
                .withSchedule(CronScheduleBuilder.cronSchedule("0 0 12 * * ?")
                        .inTimeZone(TimeZone.getTimeZone("Asia/Shanghai")).withMisfireHandlingInstructionDoNothing())
                .build();

        when(scheduler.checkExists(jobKey)).thenReturn(true);
        when(scheduler.checkExists(triggerKey)).thenReturn(true);
        when(scheduler.getJobDetail(jobKey)).thenReturn(existingJob);
        when(scheduler.getTrigger(triggerKey)).thenReturn(existingTrigger);

        quartzSchedulerService.createOrUpdateChainJob(chain, "0 0 12 * * ?", "Asia/Shanghai");

        verify(scheduler, never()).deleteJob(jobKey);
        verify(scheduler, never()).unscheduleJob(triggerKey);
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void createOrUpdateChainJobShouldDeleteOrphanTriggerAndScheduleFreshJob() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);

        JobKey jobKey = JobKey.jobKey("chain-10", "chain-group");
        TriggerKey triggerKey = TriggerKey.triggerKey("chain-trigger-10", "chain-trigger-group");
        when(scheduler.checkExists(jobKey)).thenReturn(false);
        when(scheduler.checkExists(triggerKey)).thenReturn(true);

        quartzSchedulerService.createOrUpdateChainJob(chain, "0 0 12 * * ?", "");

        verify(scheduler).unscheduleJob(triggerKey);
        ArgumentCaptor<JobDetail> jobDetailCaptor = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> triggerCaptor = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobDetailCaptor.capture(), triggerCaptor.capture());
        assertThat(jobDetailCaptor.getValue().getJobDataMap().getLong("executionTenantId")).isEqualTo(88L);
        assertThat(((CronTrigger) triggerCaptor.getValue()).getTimeZone().getID()).isEqualTo(TimeZone.getDefault().getID());
    }

    @Test
    void createOrUpdateChainJobShouldTolerateConcurrentCreateWhenDefinitionAlreadyInSync() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);

        JobKey jobKey = JobKey.jobKey("chain-10", "chain-group");
        TriggerKey triggerKey = TriggerKey.triggerKey("chain-trigger-10", "chain-trigger-group");
        JobDetail existingJob = JobBuilder.newJob(ChainExecutionJob.class)
                .withIdentity(jobKey)
                .usingJobData(new JobDataMap(SchedulingExecutionContext.builder()
                        .chainId(10L)
                        .executionTenantId(88L)
                        .build()
                        .toMap()))
                .storeDurably(true)
                .build();
        CronTrigger existingTrigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKey)
                .forJob(existingJob)
                .withSchedule(CronScheduleBuilder.cronSchedule("0 0 12 * * ?")
                        .inTimeZone(TimeZone.getTimeZone("UTC")).withMisfireHandlingInstructionDoNothing())
                .build();

        when(scheduler.checkExists(jobKey)).thenReturn(false);
        when(scheduler.checkExists(triggerKey)).thenReturn(false);
        doThrow(new ObjectAlreadyExistsException(existingJob))
                .when(scheduler)
                .scheduleJob(any(JobDetail.class), any(Trigger.class));
        when(scheduler.getJobDetail(jobKey)).thenReturn(existingJob);
        when(scheduler.getTrigger(triggerKey)).thenReturn(existingTrigger);

        quartzSchedulerService.createOrUpdateChainJob(chain, "0 0 12 * * ?", "UTC");

        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void triggerChainNowShouldUseUuidBasedJobKey() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);

        SchedulingExecutionContext executionContext = SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .username("alice")
                .chainId(10L)
                .chainRunId(77L)
                .chainVersionId(3L)
                .triggerType("MANUAL")
                .build();

        quartzSchedulerService.triggerChainNow(chain, executionContext);

        ArgumentCaptor<JobDetail> jobDetailCaptor = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> triggerCaptor = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobDetailCaptor.capture(), triggerCaptor.capture());

        JobDetail jobDetail = jobDetailCaptor.getValue();
        String jobName = jobDetail.getKey().getName();
        assertThat(jobName).startsWith("chain-trigger-now-10-");
        UUID.fromString(jobName.substring("chain-trigger-now-10-".length()));
        assertThat(jobDetail.getJobClass()).isEqualTo(ChainExecutionJob.class);
        assertThat(jobDetail.getJobDataMap().getLong("executionTenantId")).isEqualTo(88L);
        assertThat(jobDetail.getJobDataMap().getLong("chainRunId")).isEqualTo(77L);
        assertThat(jobDetail.getJobDataMap().getLong("chainVersionId")).isEqualTo(3L);
        assertThat(triggerCaptor.getValue().getKey().getName()).startsWith("trigger-" + jobName);
    }

    @Test
    void deletePauseResumeAndUpdateCronShouldOperateOnlyWhenQuartzEntriesExist() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        JobKey jobKey = JobKey.jobKey("chain-10", "chain-group");
        TriggerKey triggerKey = TriggerKey.triggerKey("chain-trigger-10", "chain-trigger-group");
        when(scheduler.checkExists(jobKey)).thenReturn(true);
        when(scheduler.checkExists(triggerKey)).thenReturn(true);

        quartzSchedulerService.deleteChainJob(10L);
        quartzSchedulerService.pauseChainJob(10L);
        quartzSchedulerService.resumeChainJob(10L);
        quartzSchedulerService.updateChainCron(10L, "0 15 * * * ?");

        verify(scheduler).deleteJob(jobKey);
        verify(scheduler).pauseJob(jobKey);
        verify(scheduler).resumeJob(jobKey);
        verify(scheduler).rescheduleJob(eq(triggerKey), any(CronTrigger.class));
    }

    @Test
    void getClusterStatusShouldReadEnvironmentPropertyFirst() throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        Environment environment = mock(Environment.class);
        QuartzSchedulerService quartzSchedulerService = new QuartzSchedulerService(scheduler, environment);

        SchedulerMetaData metaData = mock(SchedulerMetaData.class);
        when(metaData.getSchedulerName()).thenReturn("main-scheduler");
        when(metaData.getSchedulerInstanceId()).thenReturn("node-1");
        when(metaData.getNumberOfJobsExecuted()).thenReturn(12);
        when(metaData.getRunningSince()).thenReturn(new java.util.Date(123456L));
        when(scheduler.getMetaData()).thenReturn(metaData);
        when(environment.getProperty("spring.quartz.properties.org.quartz.jobStore.isClustered")).thenReturn("true");
        when(scheduler.isStarted()).thenReturn(true);
        when(scheduler.isInStandbyMode()).thenReturn(false);

        QuartzSchedulerService.ClusterStatusInfo status = quartzSchedulerService.getClusterStatus();

        assertThat(status.getSchedulerName()).isEqualTo("main-scheduler");
        assertThat(status.getSchedulerInstanceId()).isEqualTo("node-1");
        assertThat(status.isClustered()).isTrue();
        assertThat(status.getNumberOfJobsExecuted()).isEqualTo(12);
        assertThat(status.getSchedulerStarted()).isEqualTo(123456L);
        assertThat(status.isStarted()).isTrue();
        assertThat(status.isInStandbyMode()).isFalse();
    }
}
