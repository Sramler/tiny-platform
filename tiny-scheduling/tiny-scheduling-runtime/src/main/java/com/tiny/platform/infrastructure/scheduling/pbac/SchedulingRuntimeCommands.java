package com.tiny.platform.infrastructure.scheduling.pbac;
/** Application command boundary; implementations own native receipts and final source/policy fencing. */
public interface SchedulingRuntimeCommands {
    JdbcSchedulingRuntimeCommands.Result execute(String operation,long resource,Long run,Long node,String input);
}
