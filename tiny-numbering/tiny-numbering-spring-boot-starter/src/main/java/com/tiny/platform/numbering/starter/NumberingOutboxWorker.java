package com.tiny.platform.numbering.starter;

import com.tiny.platform.numbering.core.NumberingOutboxProcessor;
import org.springframework.scheduling.annotation.Scheduled;

public final class NumberingOutboxWorker {
    private final NumberingOutboxProcessor processor;
    public NumberingOutboxWorker(NumberingOutboxProcessor processor) { this.processor = processor; }

    @Scheduled(fixedDelayString = "${tiny.numbering.outbox.poll-delay:1s}")
    public void publishPendingEvents() { processor.runOnce(); }
}
