package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class TaskRouteSelectorTest {
    private final TaskRouteSelector.Node a = new TaskRouteSelector.Node("a", "node-a", 9, LocalDateTime.of(2026, 1, 2, 0, 0), 1);
    private final TaskRouteSelector.Node b = new TaskRouteSelector.Node("b", "node-b", 1, LocalDateTime.of(2026, 1, 1, 0, 0), 0);
    @Test void choosesByStableOrderAndTaskSequence() {
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.FIRST, List.of(b, a), 1, 0)).contains(a);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.LAST, List.of(a, b), 1, 0)).contains(b);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.ROUND, List.of(b, a), 1, 0)).contains(a);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.ROUND, List.of(b, a), 1, 1)).contains(b);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.ROUND, List.of(b, a), 1, 2)).contains(a);
    }
    @Test void usesUsageRecencyAndIdleTaskState() {
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.LEAST_FREQUENTLY_USED, List.of(a, b), 1, 0)).contains(b);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.LEAST_RECENTLY_USED, List.of(a, b), 1, 0)).contains(b);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.BUSYOVER, List.of(a, b), 1, 0)).contains(b);
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.BUSYOVER, List.of(a), 1, 0)).isEmpty();
    }
    @Test void failoverUsesEligibleCandidatesAndEmptySetNeverDispatches() {
        assertThat(TaskRouteSelector.select(TaskRouteStrategy.FAILOVER, List.of(b), 1, 0)).contains(b);
        for (TaskRouteStrategy strategy : TaskRouteStrategy.values()) {
            assertThat(TaskRouteSelector.select(strategy, List.of(), 1, 0)).isEmpty();
            assertThat(TaskRouteSelector.select(strategy, List.of(b), 1, 0)).contains(b);
        }
    }
    @Test void hashIgnoresInputOrderAndRandomOnlyChoosesKnownNodes() {
        for (int task = 0; task < 100; task++) {
            assertThat(TaskRouteSelector.select(TaskRouteStrategy.CONSISTENT_HASH, List.of(a, b), task, 0))
                    .isEqualTo(TaskRouteSelector.select(TaskRouteStrategy.CONSISTENT_HASH, List.of(b, a), task, 777));
            assertThat(TaskRouteSelector.select(TaskRouteStrategy.RANDOM, List.of(a, b), task, 0).orElseThrow()).isIn(a, b);
        }
    }
}
