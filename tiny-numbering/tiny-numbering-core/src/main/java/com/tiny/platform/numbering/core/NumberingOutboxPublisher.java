package com.tiny.platform.numbering.core;

@FunctionalInterface
public interface NumberingOutboxPublisher {
    void publish(NumberingOutboxEvent event) throws Exception;
}
