package com.tiny.platform.infrastructure.scheduling.config;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRepository;
import com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService;
import org.quartz.SchedulerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;

import java.util.List;
import java.util.Objects;
import com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority;

/**
 * 应用启动后根据 scheduling_chain.cron_expression 恢复 Quartz 定时任务。
 * 保证 Cron 配置持久化在业务表后，重启或 Quartz 表丢失时仍能从 DB 恢复。
 */
@Order(100)
public class QuartzCronRecoveryRunner implements ApplicationRunner {
    @org.springframework.beans.factory.annotation.Value("${scheduling.dispatcher.enabled:true}")
    private boolean dispatcherEnabled = true;

    private static final Logger logger = LoggerFactory.getLogger(QuartzCronRecoveryRunner.class);

    private final SchedulingChainRepository chainRepository;
    private final ScheduleRecoveryAuthority recoveryAuthority;
    private final QuartzSchedulerService quartzSchedulerService;

    public QuartzCronRecoveryRunner(SchedulingChainRepository chainRepository,
                                   ScheduleRecoveryAuthority recoveryAuthority,
                                   QuartzSchedulerService quartzSchedulerService) {
        this.chainRepository = chainRepository;
        this.recoveryAuthority = Objects.requireNonNull(recoveryAuthority);
        this.quartzSchedulerService = quartzSchedulerService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!dispatcherEnabled) {
            return;
        }
        try {
            List<SchedulingChain> chains = chainRepository.findAllEnabledWithCron();
            if (chains.isEmpty()) {
                logger.debug("无需要恢复的 CHAIN Cron 配置");
                return;
            }
            int ok = 0;
            for (SchedulingChain chain : chains) {
                try {
                    recoveryAuthority.recover(new ScheduleRecoveryAuthority.Definition(
                            chain.getId(), chain.getTenantId(), chain.getCronExpression(), chain.getCronTimezone(),
                            chain.getFixedRateSeconds(), chain.getMisfireStrategy()), () -> {
                        try { quartzSchedulerService.recoverMissingChainJob(chain); }
                        catch (SchedulerException failure) { throw new ScheduleRecoveryAuthority.ProjectionFailure(failure); }
                    });
                    ok++;
                } catch (SecurityException | ScheduleRecoveryAuthority.ProjectionFailure e) {
                    logger.warn("恢复 CHAIN Cron 失败, chainId: {}, cron: {}, error: {}",
                            chain.getId(), chain.getCronExpression(), e.getMessage());
                }
            }
            logger.info("Cron 重启恢复完成: 共 {} 个 CHAIN 需恢复, 成功 {}", chains.size(), ok);
        } catch (Exception e) {
            logger.error("Cron 重启恢复过程异常", e);
        }
    }
}
