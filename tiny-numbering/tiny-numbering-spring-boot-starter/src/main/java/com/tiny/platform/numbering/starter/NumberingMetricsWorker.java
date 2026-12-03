package com.tiny.platform.numbering.starter;
import org.springframework.scheduling.annotation.Scheduled;
public final class NumberingMetricsWorker {
    private final NumberingOperationalMetrics metrics;
    public NumberingMetricsWorker(NumberingOperationalMetrics metrics){this.metrics=metrics;}
    @Scheduled(fixedDelayString="${tiny.numbering.metrics.refresh-delay:30s}") public void refresh(){metrics.refresh();}
}
