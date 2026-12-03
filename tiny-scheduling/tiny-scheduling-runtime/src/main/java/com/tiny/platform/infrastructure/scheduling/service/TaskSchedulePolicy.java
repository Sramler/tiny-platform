package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import org.quartz.CronExpression;
import java.time.*;
import java.util.*;

/** Persisted trigger cursor; missed intervals are coalesced, never replayed in a loop. */
public final class TaskSchedulePolicy {
    private TaskSchedulePolicy() {}
    public static LocalDateTime next(SchedulingTask task, LocalDateTime after) {
        if ("FIX_RATE".equals(task.getScheduleType())) return after.plusSeconds(Integer.parseInt(task.getScheduleConfig()));
        if ("NONE".equals(task.getScheduleType())) return null;
        try {
            CronExpression cron = new CronExpression(task.getScheduleConfig());
            cron.setTimeZone(TimeZone.getTimeZone(ZoneId.of(task.getScheduleTimezone())));
            Date result = cron.getNextValidTimeAfter(Date.from(after.atZone(ZoneId.systemDefault()).toInstant()));
            return result == null ? null : LocalDateTime.ofInstant(result.toInstant(), ZoneId.systemDefault());
        } catch (Exception e) { throw SchedulingExceptions.validation("无效 Cron 配置"); }
    }
    public static boolean shouldFire(SchedulingTask task, LocalDateTime now, long toleranceSeconds) {
        return !task.getNextTriggerAt().isBefore(now.minusSeconds(toleranceSeconds))
                || "FIRE_ONCE_NOW".equals(task.getMisfireStrategy());
    }
}
