package com.tiny.platform.infrastructure.scheduling.service;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.domain.PageRequest;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository;
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class TaskChainFailureMonitor {
    private final SchedulingChainRunRepository runs;
    private final SchedulingService service;
    public TaskChainFailureMonitor(SchedulingChainRunRepository runs, SchedulingService service) { this.runs=runs; this.service=service; }
    @Scheduled(fixedDelay=1000)
    public void scan() {
        for (var run : runs.findUnhandledScheduleFailures(PageRequest.of(0,100))) {
            try { service.pauseFailedChainSchedule(run.getId(), run.getTenantId()); }
            catch (Exception ex) { org.slf4j.LoggerFactory.getLogger(getClass()).warn("任务链失败调度处理待重试 runId={}",run.getId()); }
        }
    }
}
