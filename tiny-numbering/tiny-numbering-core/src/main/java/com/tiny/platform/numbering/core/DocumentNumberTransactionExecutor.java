package com.tiny.platform.numbering.core;

import java.util.function.Supplier;

public interface DocumentNumberTransactionExecutor {

    <T> T required(Supplier<T> operation);

    static DocumentNumberTransactionExecutor passthrough() {
        return new DocumentNumberTransactionExecutor() {
            @Override
            public <T> T required(Supplier<T> operation) {
                return operation.get();
            }
        };
    }
}
