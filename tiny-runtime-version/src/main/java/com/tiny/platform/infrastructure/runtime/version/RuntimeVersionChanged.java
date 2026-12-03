package com.tiny.platform.infrastructure.runtime.version;

/** In-process hint. Consumers must wait for commit and reread authoritative state. */
public record RuntimeVersionChanged(RuntimeVersionKey key) {}
