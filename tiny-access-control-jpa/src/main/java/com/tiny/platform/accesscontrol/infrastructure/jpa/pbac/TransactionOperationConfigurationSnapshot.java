package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import org.springframework.transaction.support.TransactionSynchronization;

/** Bound to Spring's transaction synchronization lifecycle, including REQUIRES_NEW suspension. */
record TransactionOperationConfigurationSnapshot(JdbcOperationConfiguration owner,OperationRegistry registry)
        implements TransactionSynchronization {}
