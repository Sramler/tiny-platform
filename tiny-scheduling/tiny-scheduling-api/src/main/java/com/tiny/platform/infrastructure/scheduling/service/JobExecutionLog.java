package com.tiny.platform.infrastructure.scheduling.service;

import java.util.function.Consumer;

/** Explicit business output channel. Never write credentials or unfiltered request bodies. */
public final class JobExecutionLog {
    private static final InheritableThreadLocal<Consumer<String>> SINK = new InheritableThreadLocal<>();
    private JobExecutionLog() {}
    public static void info(String message) { Consumer<String> sink = SINK.get(); if (sink != null) sink.accept(message); }
    public static Consumer<String> capture() { Consumer<String> sink = SINK.get(); return sink == null ? ignored -> {} : sink; }
    public static AutoCloseable bind(Consumer<String> sink) {
        Consumer<String> previous = SINK.get(); SINK.set(sink);
        return () -> { if (previous == null) SINK.remove(); else SINK.set(previous); };
    }
}
