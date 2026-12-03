package com.tiny.platform.infrastructure.scheduling.pbac;
import tools.jackson.databind.JsonNode;
/** Current-source, complete-graph commands; no partial status or direct child writes. */
public interface SchedulingChainVersionCommands {
    record Result(String id,String revision,String chainRevision,String status) {}
    Result execute(boolean platform,String verb,String chainId,String versionId,JsonNode command);
}
