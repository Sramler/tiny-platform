package com.tiny.platform.workflow.api;

/** Explicit operational projection; never returns arbitrary engine database properties. */
public record WorkflowEngineInfo(String engine,String version) {}
