package com.tiny.platform.numbering.core;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

public final class ScheduledRulePublicationProcessor {
    private final ScheduledRulePublicationStore schedules;
    private final ScheduledRulePublicationExecutor executor;
    private final Clock clock;
    public ScheduledRulePublicationProcessor(ScheduledRulePublicationStore schedules,ScheduledRulePublicationExecutor executor,Clock clock) {
        this.schedules=Objects.requireNonNull(schedules);this.executor=Objects.requireNonNull(executor);this.clock=Objects.requireNonNull(clock);
    }
    public boolean processOne() {
        var now=clock.instant();var claimed=schedules.claimDue(now,now.plus(Duration.ofMinutes(5)));if(claimed.isEmpty())return false;var task=claimed.get();
        try{executor.execute(task);}
        catch(RuntimeException exception){schedules.fail(task,"Publication execution rejected",clock.instant());}
        return true;
    }
    public int processBatch(int limit){int processed=0;while(processed<Math.max(1,Math.min(limit,100))&&processOne())processed++;return processed;}
}
