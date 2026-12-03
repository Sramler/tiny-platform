package com.tiny.platform.accesscontrol.application.pbac;

import java.util.function.Supplier;

/** Mandatory application execution boundary; callers cannot submit identity, grants or policy facts. */
public interface PbacOperationExecutor {
    <T> T execute(PbacExecutionService.Invocation invocation, Supplier<T> operation);
}
