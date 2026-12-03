package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.DocumentNumberTransactionExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

public final class JdbcDocumentNumberTransactionExecutor implements DocumentNumberTransactionExecutor {

    private final TransactionTemplate transactionTemplate;

    public JdbcDocumentNumberTransactionExecutor(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T required(Supplier<T> operation) {
        T result = transactionTemplate.execute(status -> operation.get());
        return Objects.requireNonNull(result, "document number transaction returned no result");
    }
}
