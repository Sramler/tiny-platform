package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.job.ChainExecutionJob;
import org.quartz.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Quartz 调度器服务
 * 负责管理 Quartz Job 和 Trigger
 */
public class QuartzSchedulerService {

    private static final Logger logger = LoggerFactory.getLogger(QuartzSchedulerService.class);

    private final Scheduler scheduler;
    private final Environment environment;

    public QuartzSchedulerService(Scheduler scheduler, Environment environment) {
        this.scheduler = scheduler;
        this.environment = environment;
    }

    /**
     * 创建或更新 CHAIN 的 Quartz Job（用于定时调度）
     * @param chain CHAIN 对象
     * @param cronExpression Cron 表达式
     * @param cronTimezone 时区（可选，为空则使用系统默认时区）
     */
    @Transactional
    public void createOrUpdateChainJob(SchedulingChain chain, String cronExpression, String cronTimezone) throws SchedulerException {
        if (chain.getFixedRateSeconds()==null && (cronExpression == null || cronExpression.trim().isEmpty())) {
            logger.debug("CHAIN {} 没有配置 cron 表达式，跳过创建 Job", chain.getId());
            return;
        }

        String jobKey = "chain-" + chain.getId();
        String triggerKey = "chain-trigger-" + chain.getId();
        JobKey jobKeyObj = JobKey.jobKey(jobKey, "chain-group");
        TriggerKey triggerKeyObj = TriggerKey.triggerKey(triggerKey, "chain-trigger-group");
        boolean jobExists = scheduler.checkExists(jobKeyObj);
        boolean triggerExists = scheduler.checkExists(triggerKeyObj);

        if (jobExists && triggerExists && isChainJobInSync(jobKeyObj, triggerKeyObj, chain, cronExpression, cronTimezone)) {
            logger.debug("CHAIN Cron 配置已同步，跳过重复更新, chainId: {}, cron: {}, timezone: {}",
                    chain.getId(), cronExpression, cronTimezone != null ? cronTimezone : "系统默认");
            return;
        }

        // 如果 Job 已存在，先删除
        if (jobExists) {
            scheduler.deleteJob(jobKeyObj);
            logger.debug("删除已存在的 CHAIN Job, chainId: {}, jobKey: {}", chain.getId(), jobKey);
        } else if (triggerExists) {
            scheduler.unscheduleJob(triggerKeyObj);
            logger.debug("删除残留的 CHAIN Trigger, chainId: {}, triggerKey: {}", chain.getId(), triggerKey);
        }

        // 创建新的 JobDetail
        SchedulingExecutionContext executionContext = SchedulingExecutionContext.builder()
                .chainId(chain.getId())
                .executionTenantId(chain.getTenantId())
                .username("Quartz Scheduler")
                .triggerType("SCHEDULE")
                .build();
        JobDetail jobDetail = JobBuilder.newJob(ChainExecutionJob.class)
                .withIdentity(jobKeyObj)
                .usingJobData(new JobDataMap(executionContext.toMap()))
                .storeDurably(true)
                .build();

        // 创建 Cron Trigger（支持时区）
        Trigger trigger;
        if (chain.getFixedRateSeconds()!=null) {
            SimpleScheduleBuilder fixed = SimpleScheduleBuilder.simpleSchedule()
                    .withIntervalInSeconds(chain.getFixedRateSeconds()).repeatForever();
            if ("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())) fixed.withMisfireHandlingInstructionNowWithExistingCount();
            else fixed.withMisfireHandlingInstructionNextWithExistingCount();
            trigger = TriggerBuilder.newTrigger().withIdentity(triggerKeyObj).forJob(jobDetail)
                    .startAt(new java.util.Date(System.currentTimeMillis()+chain.getFixedRateSeconds()*1000L))
                    .withSchedule(fixed).build();
        } else {
        CronScheduleBuilder scheduleBuilder = CronScheduleBuilder.cronSchedule(cronExpression);
        if ("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())) scheduleBuilder.withMisfireHandlingInstructionFireAndProceed();
        else scheduleBuilder.withMisfireHandlingInstructionDoNothing();
        if (cronTimezone != null && !cronTimezone.trim().isEmpty()) {
            try {
                scheduleBuilder.inTimeZone(java.util.TimeZone.getTimeZone(cronTimezone.trim()));
            } catch (Exception e) {
                logger.warn("时区无效，使用系统默认时区, chainId: {}, timezone: {}, error: {}", 
                        chain.getId(), cronTimezone, e.getMessage());
            }
        }
        
        trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKeyObj)
                .forJob(jobDetail)
                .withSchedule(scheduleBuilder)
                .build();
        }
        try {
            scheduler.scheduleJob(jobDetail, trigger);
        } catch (ObjectAlreadyExistsException e) {
            if (isChainJobInSync(jobKeyObj, triggerKeyObj, chain, cronExpression, cronTimezone)) {
                logger.info("CHAIN Cron 已被其他节点同步，跳过重复创建, chainId: {}, jobKey: {}", chain.getId(), jobKey);
                return;
            }
            throw e;
        }
        logger.info("创建/更新 CHAIN 定时调度 Job, chainId: {}, jobKey: {}, cron: {}, timezone: {}", 
                chain.getId(), jobKey, cronExpression, cronTimezone != null ? cronTimezone : "系统默认");
    }

    /** Missing-only recovery; existing projections are never updated or removed. */
    public void recoverMissingChainJob(SchedulingChain chain) throws SchedulerException {
        String cronExpression = chain.getCronExpression();
        String cronTimezone = chain.getCronTimezone();
        JobKey jobKeyObj = JobKey.jobKey("chain-" + chain.getId(), "chain-group");
        TriggerKey triggerKeyObj = TriggerKey.triggerKey("chain-trigger-" + chain.getId(), "chain-trigger-group");
        if (scheduler.checkExists(jobKeyObj) || scheduler.checkExists(triggerKeyObj)) return;
        // 创建新的 JobDetail
        SchedulingExecutionContext executionContext = SchedulingExecutionContext.builder()
                .chainId(chain.getId())
                .executionTenantId(chain.getTenantId())
                .username("Quartz Scheduler")
                .triggerType("SCHEDULE")
                .build();
        JobDetail jobDetail = JobBuilder.newJob(ChainExecutionJob.class)
                .withIdentity(jobKeyObj)
                .usingJobData(new JobDataMap(executionContext.toMap()))
                .storeDurably(true)
                .build();

        // 创建 Cron Trigger（支持时区）
        Trigger trigger;
        if (chain.getFixedRateSeconds()!=null) {
            SimpleScheduleBuilder fixed = SimpleScheduleBuilder.simpleSchedule()
                    .withIntervalInSeconds(chain.getFixedRateSeconds()).repeatForever();
            if ("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())) fixed.withMisfireHandlingInstructionNowWithExistingCount();
            else fixed.withMisfireHandlingInstructionNextWithExistingCount();
            trigger = TriggerBuilder.newTrigger().withIdentity(triggerKeyObj).forJob(jobDetail)
                    .startAt(new java.util.Date(System.currentTimeMillis()+chain.getFixedRateSeconds()*1000L))
                    .withSchedule(fixed).build();
        } else {
        CronScheduleBuilder scheduleBuilder = CronScheduleBuilder.cronSchedule(cronExpression);
        if ("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())) scheduleBuilder.withMisfireHandlingInstructionFireAndProceed();
        else scheduleBuilder.withMisfireHandlingInstructionDoNothing();
        if (cronTimezone != null && !cronTimezone.trim().isEmpty()) {
            try {
                scheduleBuilder.inTimeZone(java.util.TimeZone.getTimeZone(cronTimezone.trim()));
            } catch (Exception e) {
                logger.warn("时区无效，使用系统默认时区, chainId: {}, timezone: {}, error: {}", 
                        chain.getId(), cronTimezone, e.getMessage());
            }
        }
        
        trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKeyObj)
                .forJob(jobDetail)
                .withSchedule(scheduleBuilder)
                .build();
        }
        try { scheduler.scheduleJob(jobDetail, trigger); }
        catch (ObjectAlreadyExistsException concurrentRecovery) {
            // Another node won the atomic insertion. It owns its projection.
        }
    }

    private boolean isChainJobInSync(
            JobKey jobKey,
            TriggerKey triggerKey,
            SchedulingChain chain,
            String cronExpression,
            String cronTimezone) throws SchedulerException {
        Trigger existingTrigger = scheduler.getTrigger(triggerKey);
        if (chain.getFixedRateSeconds()!=null) {
            JobDetail job = scheduler.getJobDetail(jobKey);
            return existingTrigger instanceof SimpleTrigger fixed && job!=null
                    && fixed.getRepeatInterval()==chain.getFixedRateSeconds()*1000L
                    && fixed.getRepeatCount()==SimpleTrigger.REPEAT_INDEFINITELY
                    && fixed.getMisfireInstruction()==("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())
                        ? SimpleTrigger.MISFIRE_INSTRUCTION_RESCHEDULE_NOW_WITH_EXISTING_REPEAT_COUNT
                        : SimpleTrigger.MISFIRE_INSTRUCTION_RESCHEDULE_NEXT_WITH_EXISTING_COUNT)
                    && Objects.equals(asLong(job.getJobDataMap().get(SchedulingExecutionContext.JOB_DATA_CHAIN_ID)),chain.getId())
                    && Objects.equals(asLong(job.getJobDataMap().get(SchedulingExecutionContext.JOB_DATA_EXECUTION_TENANT_ID)),chain.getTenantId());
        }
        if (!(existingTrigger instanceof CronTrigger cronTrigger)) {
            return false;
        }
        JobDetail existingJob = scheduler.getJobDetail(jobKey);
        if (existingJob == null) {
            return false;
        }

        String expectedCron = cronExpression.trim();
        String expectedTimezoneId = normalizeTimezoneId(cronTimezone);
        String actualTimezoneId = cronTrigger.getTimeZone() != null
                ? cronTrigger.getTimeZone().getID()
                : TimeZone.getDefault().getID();

        JobDataMap jobDataMap = existingJob.getJobDataMap();
        Long existingChainId = asLong(jobDataMap != null ? jobDataMap.get(SchedulingExecutionContext.JOB_DATA_CHAIN_ID) : null);
        Long existingExecutionTenantId = asLong(jobDataMap != null
                ? jobDataMap.get(SchedulingExecutionContext.JOB_DATA_EXECUTION_TENANT_ID)
                : null);

        return Objects.equals(cronTrigger.getCronExpression(), expectedCron)
                && cronTrigger.getMisfireInstruction() == ("FIRE_ONCE_NOW".equals(chain.getMisfireStrategy())
                    ? CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW : CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING)
                && Objects.equals(actualTimezoneId, expectedTimezoneId)
                && Objects.equals(existingChainId, chain.getId())
                && Objects.equals(existingExecutionTenantId, chain.getTenantId());
    }

    private String normalizeTimezoneId(String cronTimezone) {
        if (cronTimezone == null || cronTimezone.trim().isEmpty()) {
            return TimeZone.getDefault().getID();
        }
        return TimeZone.getTimeZone(cronTimezone.trim()).getID();
    }

    private Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        return null;
    }

    /**
     * 创建或更新 CHAIN 的 Quartz Job（兼容旧调用，使用系统默认时区）
     */
    @Transactional
    public void createOrUpdateChainJob(SchedulingChain chain, String cronExpression) throws SchedulerException {
        createOrUpdateChainJob(chain, cronExpression, null);
    }

    /**
     * 立即触发 CHAIN 执行（创建一次性 Job）
     */
    @Transactional
    public void triggerChainNow(SchedulingChain chain, SchedulingExecutionContext executionContext) throws SchedulerException {
        String jobKey = "chain-trigger-now-" + chain.getId() + "-" + UUID.randomUUID();

        SchedulingExecutionContext jobExecutionContext = executionContext != null
                ? executionContext
                : SchedulingExecutionContext.builder().chainId(chain.getId()).executionTenantId(chain.getTenantId()).build();
        JobDataMap jobDataMap = new JobDataMap(jobExecutionContext.toMap());

        JobDetail jobDetail = JobBuilder.newJob(ChainExecutionJob.class)
                .withIdentity(jobKey, "chain-trigger-group")
                .usingJobData(jobDataMap)
                .storeDurably(false)
                .build();

        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + jobKey, "chain-trigger-group")
                .startNow()
                .build();

        scheduler.scheduleJob(jobDetail, trigger);
        logger.info("立即触发 CHAIN 执行, chainId: {}, chainRunId: {}, chainVersionId: {}, jobKey: {}", 
                chain.getId(), jobExecutionContext.getChainRunId(), jobExecutionContext.getChainVersionId(), jobKey);
    }

    @Transactional
    public void triggerChainNow(SchedulingChain chain, Long chainRunId, Long chainVersionId) throws SchedulerException {
        triggerChainNow(chain, SchedulingExecutionContext.builder()
                .chainId(chain.getId())
                .chainRunId(chainRunId)
                .chainVersionId(chainVersionId)
                .executionTenantId(chain.getTenantId())
                .username("Quartz Scheduler")
                .triggerType(chainRunId != null && chainRunId > 0 ? "MANUAL" : "SCHEDULE")
                .build());
    }

    /**
     * 删除 CHAIN 的 Quartz Job
     */
    @Transactional
    public void deleteChainJob(Long chainId) throws SchedulerException {
        String jobKey = "chain-" + chainId;
        JobKey jobKeyObj = JobKey.jobKey(jobKey, "chain-group");
        
        if (scheduler.checkExists(jobKeyObj)) {
            scheduler.deleteJob(jobKeyObj);
            logger.info("删除 CHAIN Job, chainId: {}, jobKey: {}", chainId, jobKey);
        }
    }

    /**
     * 暂停 CHAIN 的 Quartz Job
     */
    @Transactional
    public void pauseChainJob(Long chainId) throws SchedulerException {
        String jobKey = "chain-" + chainId;
        JobKey jobKeyObj = JobKey.jobKey(jobKey, "chain-group");
        
        if (scheduler.checkExists(jobKeyObj)) {
            scheduler.pauseJob(jobKeyObj);
            logger.info("暂停 CHAIN Job, chainId: {}, jobKey: {}", chainId, jobKey);
        }
    }

    /**
     * 恢复 CHAIN 的 Quartz Job
     */
    @Transactional
    public void resumeChainJob(Long chainId) throws SchedulerException {
        String jobKey = "chain-" + chainId;
        JobKey jobKeyObj = JobKey.jobKey(jobKey, "chain-group");
        
        if (scheduler.checkExists(jobKeyObj)) {
            scheduler.resumeJob(jobKeyObj);
            logger.info("恢复 CHAIN Job, chainId: {}, jobKey: {}", chainId, jobKey);
        }
    }

    /**
     * 更新 CHAIN 的 Cron 表达式
     */
    @Transactional
    public void updateChainCron(Long chainId, String cronExpression) throws SchedulerException {
        String triggerKey = "chain-trigger-" + chainId;
        TriggerKey triggerKeyObj = TriggerKey.triggerKey(triggerKey, "chain-trigger-group");
        
        if (scheduler.checkExists(triggerKeyObj)) {
            CronTrigger newTrigger = TriggerBuilder.newTrigger()
                    .withIdentity(triggerKeyObj)
                    .withSchedule(CronScheduleBuilder.cronSchedule(cronExpression))
                    .build();
            scheduler.rescheduleJob(triggerKeyObj, newTrigger);
            logger.info("更新 CHAIN Cron, chainId: {}, cron: {}", chainId, cronExpression);
        }
    }

    /**
     * 检查 Quartz 是否以集群模式运行
     * 
     * @return 集群状态信息
     */
    public ClusterStatusInfo getClusterStatus() {
        try {
            SchedulerMetaData metaData = scheduler.getMetaData();
            String schedulerName = metaData.getSchedulerName();
            String schedulerInstanceId = metaData.getSchedulerInstanceId();
            int numberOfJobsExecuted = metaData.getNumberOfJobsExecuted();
            
            // 从配置中读取集群状态
            // 优先从 Spring 环境配置读取，如果不存在则尝试从 Scheduler 上下文获取
            boolean isClustered = false;
            try {
                String clusteredProperty = environment.getProperty("spring.quartz.properties.org.quartz.jobStore.isClustered");
                if (clusteredProperty != null) {
                    isClustered = Boolean.parseBoolean(clusteredProperty);
                    } else {
                        // 尝试从 Scheduler 上下文获取
                        Object clusteredObj = scheduler.getContext().get("org.quartz.jobStore.isClustered");
                        if (clusteredObj != null) {
                            isClustered = Boolean.parseBoolean(clusteredObj.toString());
                        } else {
                            logger.debug("无法从配置中获取集群状态，使用默认值 false");
                        }
                    }
            } catch (Exception e) {
                logger.warn("读取集群配置失败，默认使用 false", e);
            }
            
            // 获取启动时间
            long schedulerStarted = 0;
            try {
                if (metaData.getRunningSince() != null) {
                    schedulerStarted = metaData.getRunningSince().getTime();
                }
            } catch (Exception e) {
                logger.debug("无法获取调度器启动时间", e);
            }
            
            return new ClusterStatusInfo(
                    schedulerName,
                    schedulerInstanceId,
                    isClustered,
                    numberOfJobsExecuted,
                    schedulerStarted,
                    scheduler.isStarted(),
                    scheduler.isInStandbyMode()
            );
        } catch (SchedulerException e) {
            logger.error("获取 Quartz 集群状态失败", e);
            return new ClusterStatusInfo(
                    "UNKNOWN",
                    "UNKNOWN",
                    false,
                    0,
                    0,
                    false,
                    false
            );
        }
    }

    /**
     * Quartz 集群状态信息
     */
    public static class ClusterStatusInfo {
        private final String schedulerName;
        private final String schedulerInstanceId;
        private final boolean isClustered;
        private final int numberOfJobsExecuted;
        private final long schedulerStarted;
        private final boolean isStarted;
        private final boolean isInStandbyMode;

        public ClusterStatusInfo(String schedulerName, String schedulerInstanceId, boolean isClustered,
                                 int numberOfJobsExecuted, long schedulerStarted, boolean isStarted, boolean isInStandbyMode) {
            this.schedulerName = schedulerName;
            this.schedulerInstanceId = schedulerInstanceId;
            this.isClustered = isClustered;
            this.numberOfJobsExecuted = numberOfJobsExecuted;
            this.schedulerStarted = schedulerStarted;
            this.isStarted = isStarted;
            this.isInStandbyMode = isInStandbyMode;
        }

        public String getSchedulerName() {
            return schedulerName;
        }

        public String getSchedulerInstanceId() {
            return schedulerInstanceId;
        }

        public boolean isClustered() {
            return isClustered;
        }

        public int getNumberOfJobsExecuted() {
            return numberOfJobsExecuted;
        }

        public long getSchedulerStarted() {
            return schedulerStarted;
        }

        public boolean isStarted() {
            return isStarted;
        }

        public boolean isInStandbyMode() {
            return isInStandbyMode;
        }

        @Override
        public String toString() {
            return String.format(
                    "Quartz Scheduler Status: name=%s, instanceId=%s, clustered=%s, jobsExecuted=%d, started=%s, standby=%s",
                    schedulerName, schedulerInstanceId, isClustered, numberOfJobsExecuted, isStarted, isInStandbyMode
            );
        }
    }
}
