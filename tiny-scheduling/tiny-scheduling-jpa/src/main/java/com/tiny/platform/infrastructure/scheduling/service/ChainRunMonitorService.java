package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainRun;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CHAIN 运行监控服务
 * 负责监控 CHAIN 运行状态并更新最终状态，包括：不可达 PENDING→SKIPPED 收敛、Run 终态判定。
 */
public class ChainRunMonitorService {

    private static final Logger logger = LoggerFactory.getLogger(ChainRunMonitorService.class);

    private static final int CHAIN_RUN_PAGE_SIZE = 100;
    private static final int MAX_CHAIN_RUNS_PER_CYCLE = 300;

    /** Run 已终态时不再更新，避免覆盖 CANCELLED 等 */
    private static final Set<String> RUN_TERMINAL_STATUSES = Set.of("SUCCESS", "FAILED", "PARTIAL_FAILED", "CANCELLED");

    private final SchedulingChainRunRepository chainRunRepository;
    private final SchedulingTaskInstanceRepository taskInstanceRepository;
    private final DependencyCheckerService dependencyChecker;

    @Autowired
    public ChainRunMonitorService(
            SchedulingChainRunRepository chainRunRepository,
            SchedulingTaskInstanceRepository taskInstanceRepository,
            DependencyCheckerService dependencyChecker) {
        this.chainRunRepository = chainRunRepository;
        this.taskInstanceRepository = taskInstanceRepository;
        this.dependencyChecker = dependencyChecker;
    }

    /**
     * 定时检查并更新 CHAIN 运行状态
     * 每 10 秒执行一次
     */
    @Scheduled(fixedDelay = 10000)
    public void monitorChainRuns() {
        int processed = 0;
        try {
            while (processed < MAX_CHAIN_RUNS_PER_CYCLE) {
                Page<SchedulingChainRun> page = chainRunRepository.findByStatus("RUNNING", PageRequest.of(0, CHAIN_RUN_PAGE_SIZE));
                if (!page.hasContent()) {
                    break;
                }
                for (SchedulingChainRun run : page.getContent()) {
                    if (processed >= MAX_CHAIN_RUNS_PER_CYCLE) {
                        return;
                    }
                    updateChainRunStatus(run);
                    processed++;
                }
                if (page.getNumberOfElements() < CHAIN_RUN_PAGE_SIZE) {
                    break;
                }
            }
        } catch (Exception e) {
            logger.error("监控 CHAIN 运行状态失败", e);
        }
    }

    /**
     * 更新 CHAIN 运行状态
     * 包含：不可达 PENDING→SKIPPED 收敛、按实例状态统计、Run 终态判定（不覆盖 CANCELLED）。
     */
    @Transactional
    public void updateChainRunStatus(SchedulingChainRun run) {
        if (run.getStatus() != null && RUN_TERMINAL_STATUSES.contains(run.getStatus())) {
            return;
        }

        List<SchedulingTaskInstance> instances = taskInstanceRepository.findByChainRunId(run.getId());
        if (instances.isEmpty()) {
            logger.warn("CHAIN Run {} 没有任务实例", run.getId());
            return;
        }

        // 仅当 Run 已无 RUNNING/RESERVED（无活跃执行）时才做 PENDING→SKIPPED 收敛，避免过早 SKIP 后用户重试上游时下游无法恢复
        long runningCount = instances.stream()
                .filter(i -> i.isExecutionActive() || "RUNNING".equals(i.getStatus()) || "RESERVED".equals(i.getStatus()))
                .count();
        // Retried attempts are immutable history, not additional graph nodes. Still fence on
        // any physically active old attempt before reducing the graph to its latest instances.
        instances = latestNodes(instances);
        if (runningCount == 0) {
            boolean changed;
            do {
                changed = false;
                for (SchedulingTaskInstance inst : instances) {
                    if (!"PENDING".equals(inst.getStatus())) {
                        continue;
                    }
                    if (dependencyChecker.hasAnyUpstreamInTerminalFailOrSkipped(inst, instances)) {
                        inst.setStatus("SKIPPED");
                        taskInstanceRepository.save(inst);
                        changed = true;
                    }
                }
                if (changed) {
                    instances = latestNodes(taskInstanceRepository.findByChainRunId(run.getId()));
                }
            } while (changed);
        }

        // 统计任务状态（含 SKIPPED、CANCELLED、PAUSED）
        long total = instances.size();
        long success = countStatus(instances, "SUCCESS");
        long failed = countStatus(instances, "FAILED");
        long running = instances.stream()
                .filter(i -> "RUNNING".equals(i.getStatus()) || "RESERVED".equals(i.getStatus()))
                .count();
        long pending = countStatus(instances, "PENDING");
        long skipped = countStatus(instances, "SKIPPED");
        long cancelled = countStatus(instances, "CANCELLED");
        long paused = countStatus(instances, "PAUSED");

        // 终态判定：无 RUNNING/PENDING 时再判终态
        String newStatus;
        if (runningCount > 0 || running > 0 || pending > 0 || paused > 0) {
            newStatus = "RUNNING";
        } else if (success == total) {
            newStatus = "SUCCESS";
        } else if (failed > 0) {
            newStatus = success > 0 ? "PARTIAL_FAILED" : "FAILED";
        } else if (cancelled == total) {
            newStatus = "CANCELLED";
        } else {
            // 其余为 SUCCESS/SKIPPED/PAUSED 等，无失败则视为成功
            newStatus = "SUCCESS";
        }

        String previousStatus = run.getStatus();
        if (!newStatus.equals(previousStatus)) {
            run.setStatus(newStatus);
            if (RUN_TERMINAL_STATUSES.contains(newStatus)) {
                run.setEndTime(LocalDateTime.now());
            }
            chainRunRepository.save(run);
            logger.info("CHAIN Run {} 状态更新: {} -> {}, 成功: {}, 失败: {}, 跳过: {}, 取消: {}, 暂停: {}",
                    run.getId(), previousStatus, newStatus, success, failed, skipped, cancelled, paused);
        }
    }

    private static long countStatus(List<SchedulingTaskInstance> instances, String status) {
        return instances.stream().filter(i -> status.equals(i.getStatus())).count();
    }

    private static List<SchedulingTaskInstance> latestNodes(List<SchedulingTaskInstance> instances) {
        Map<String, SchedulingTaskInstance> latest = new LinkedHashMap<>();
        List<SchedulingTaskInstance> unkeyed = new ArrayList<>();
        for (SchedulingTaskInstance instance : instances) {
            if (instance.getNodeCode() == null || instance.getId() == null) {
                unkeyed.add(instance);
            } else {
                latest.merge(instance.getNodeCode(), instance, (a, b) -> a.getId() > b.getId() ? a : b);
            }
        }
        unkeyed.addAll(latest.values());
        return unkeyed;
    }
}
