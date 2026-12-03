package com.tiny.platform.infrastructure.scheduling.pbac;
import tools.jackson.databind.JsonNode;
public interface SchedulingTaskTypeCommands {
    record Result(String id,String revision) {}
    Result execute(boolean platform,String verb,String id,JsonNode command);
}
