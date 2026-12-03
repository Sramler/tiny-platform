package com.tiny.platform.infrastructure.scheduling.pbac;
import tools.jackson.databind.JsonNode;
public interface SchedulingChainViewportCommands {
    record Result(String versionId,String viewportRevision) {}
    Result execute(boolean platform,String chainId,String versionId,JsonNode command);
}
