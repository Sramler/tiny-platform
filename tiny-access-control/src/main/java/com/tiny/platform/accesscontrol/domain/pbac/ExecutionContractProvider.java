package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.Collection;

/** Pure business implementation declarations, independent of customer authorization configuration. */
public interface ExecutionContractProvider {
    Collection<ExecutionContract.Module> modules();
    default Collection<ExecutionContract.HttpCommand> httpCommands() { return java.util.List.of(); }
}
