package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.*;

class TaskSchedulePolicyTest {
    private final LocalDateTime now = LocalDateTime.of(2026, 9, 10, 10, 0);

    @Test void misfiresAreIgnoredOrCoalescedToOneDecision() {
        var task = new SchedulingTask(); task.setNextTriggerAt(now.minusDays(3));
        assertThat(TaskSchedulePolicy.shouldFire(task, now, 5)).isFalse();
        task.setMisfireStrategy("FIRE_ONCE_NOW");
        assertThat(TaskSchedulePolicy.shouldFire(task, now, 5)).isTrue();
        task.setMisfireStrategy("DO_NOTHING"); task.setNextTriggerAt(now.minusSeconds(5));
        assertThat(TaskSchedulePolicy.shouldFire(task, now, 5)).isTrue();
    }

    @Test void ignoreOnlySkipsBeyondToleranceAndNextCursorStartsFromNow() {
        var task = new SchedulingTask();
        task.setScheduleType("FIX_RATE"); task.setScheduleConfig("60");
        task.setMisfireStrategy("DO_NOTHING");
        task.setNextTriggerAt(now.minusSeconds(5).minusNanos(1));
        assertThat(TaskSchedulePolicy.shouldFire(task, now, 5)).isFalse();
        task.setNextTriggerAt(now.minusSeconds(5));
        assertThat(TaskSchedulePolicy.shouldFire(task, now, 5)).isTrue();
        for (String policy : new String[]{"DO_NOTHING", "FIRE_ONCE_NOW"}) {
            task.setMisfireStrategy(policy);
            task.setNextTriggerAt(now.minusDays(3));
            assertThat(TaskSchedulePolicy.next(task, now)).isEqualTo(now.plusSeconds(60));
        }
    }




}
