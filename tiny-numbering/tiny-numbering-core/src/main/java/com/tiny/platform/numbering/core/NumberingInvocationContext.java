package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

public final class NumberingInvocationContext {
    private static final ThreadLocal<Invocation> CURRENT = new ThreadLocal<>();

    private NumberingInvocationContext() {}

    public static Invocation current() {
        var value = CURRENT.get();
        return value == null ? Invocation.embedded() : value;
    }

    public static void set(Invocation metadata) {
        CURRENT.set(metadata == null ? Invocation.embedded() : metadata);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
