package com.tiny.platform.numbering.server;

import com.tiny.platform.numbering.core.ScheduledRulePublicationProcessor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class ScheduledPublicationWorker {
    private final ScheduledRulePublicationProcessor processor;

    public ScheduledPublicationWorker(ScheduledRulePublicationProcessor processor) {
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${tiny.numbering.publication.poll-delay:5s}")
    public void publishDueRules() {
        processor.processBatch(50);
    }
}
