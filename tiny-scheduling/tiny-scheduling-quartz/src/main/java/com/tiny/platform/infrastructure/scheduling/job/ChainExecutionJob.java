package com.tiny.platform.infrastructure.scheduling.job;

import com.tiny.platform.infrastructure.scheduling.service.SchedulingChainExecutionPort;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext;
import org.quartz.Job;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;

/**
 * 任务链 执行 Job
 * 由 Quartz 调度触发，执行 任务链
 */
public class ChainExecutionJob implements Job {

    private static final Logger logger = LoggerFactory.getLogger(ChainExecutionJob.class);

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        JobDataMap jobDataMap = context.getJobDetail().getJobDataMap();
        SchedulingExecutionContext executionContext = SchedulingExecutionContext.fromMap(jobDataMap);
        Long chainId = executionContext.getChainId();
        Long chainRunId = executionContext.getChainRunId();

        boolean isManualTrigger = (chainRunId != null && chainRunId > 0);
        logger.info("开始执行 任务链, chainId: {}, chainRunId: {}, isManualTrigger: {}", chainId, chainRunId, isManualTrigger);

        // 从 ApplicationContext 获取 Bean（因为 Job 实例由 Quartz 管理，不能使用 @Autowired）
        ApplicationContext applicationContext;
        try {
            applicationContext = (ApplicationContext) context.getScheduler()
                    .getContext().get("applicationContext");
        } catch (Exception e) {
            logger.error("无法获取 ApplicationContext", e);
            throw new JobExecutionException("无法获取 ApplicationContext", e);
        }
        if (applicationContext == null) {
            throw new JobExecutionException("无法获取 ApplicationContext");
        }

        // 获取 SchedulingService，调用带事务的方法
        SchedulingChainExecutionPort schedulingService = applicationContext.getBean(SchedulingChainExecutionPort.class);

        try {
            // 调用 Service 方法，确保事务一致性
            schedulingService.executeChain(executionContext);
            logger.info("任务链执行完成, chainId: {}, chainRunId: {}", chainId, chainRunId);
        } catch (Exception e) {
            logger.error("任务链执行失败, chainId: {}, chainRunId: {}", chainId, chainRunId, e);
            throw new JobExecutionException("任务链执行失败", e);
        }
    }
}
