package com.tiny.platform.infrastructure.scheduling.service;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

public final class SchedulingExecutionContext implements Serializable {

    public static final String JOB_DATA_CHAIN_ID = "chainId";
    public static final String JOB_DATA_CHAIN_RUN_ID = "chainRunId";
    public static final String JOB_DATA_CHAIN_VERSION_ID = "chainVersionId";
    public static final String JOB_DATA_EXECUTION_TENANT_ID = "executionTenantId";
    public static final String JOB_DATA_USER_ID = "userId";
    public static final String JOB_DATA_USERNAME = "username";
    public static final String JOB_DATA_TRIGGER_TYPE = "triggerType";

    private final Long executionTenantId;
    private final String userId;
    private final String username;
    private final Long chainId;
    private final Long chainRunId;
    private final Long chainVersionId;
    private final String triggerType;

    private SchedulingExecutionContext(Builder builder) {
        this.executionTenantId = builder.executionTenantId;
        this.userId = builder.userId;
        this.username = builder.username;
        this.chainId = builder.chainId;
        this.chainRunId = builder.chainRunId;
        this.chainVersionId = builder.chainVersionId;
        this.triggerType = builder.triggerType;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static SchedulingExecutionContext fromMap(Map<String, ?> jobDataMap) {
        return builder()
                .chainId(getLong(jobDataMap, JOB_DATA_CHAIN_ID))
                .chainRunId(getLong(jobDataMap, JOB_DATA_CHAIN_RUN_ID))
                .chainVersionId(getLong(jobDataMap, JOB_DATA_CHAIN_VERSION_ID))
                .executionTenantId(getLong(jobDataMap, JOB_DATA_EXECUTION_TENANT_ID))
                .userId(getString(jobDataMap, JOB_DATA_USER_ID))
                .username(getString(jobDataMap, JOB_DATA_USERNAME))
                .triggerType(getString(jobDataMap, JOB_DATA_TRIGGER_TYPE))
                .build();
    }

    public Map<String, Object> toMap() {
        Map<String, Object> jobDataMap = new LinkedHashMap<>();
        put(jobDataMap, JOB_DATA_CHAIN_ID, chainId);
        put(jobDataMap, JOB_DATA_CHAIN_RUN_ID, chainRunId);
        put(jobDataMap, JOB_DATA_CHAIN_VERSION_ID, chainVersionId);
        put(jobDataMap, JOB_DATA_EXECUTION_TENANT_ID, executionTenantId);
        put(jobDataMap, JOB_DATA_USER_ID, userId);
        put(jobDataMap, JOB_DATA_USERNAME, username);
        put(jobDataMap, JOB_DATA_TRIGGER_TYPE, triggerType);
        return jobDataMap;
    }

    public Long getExecutionTenantId() {
        return executionTenantId;
    }

    public String getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public Long getChainId() {
        return chainId;
    }

    public Long getChainRunId() {
        return chainRunId;
    }

    public Long getChainVersionId() {
        return chainVersionId;
    }

    public String getTriggerType() {
        return triggerType;
    }

    private static void put(Map<String, Object> jobDataMap, String key, Object value) {
        if (value != null) {
            jobDataMap.put(key, value);
        }
    }

    private static Long getLong(Map<String, ?> jobDataMap, String key) {
        if (jobDataMap == null || !jobDataMap.containsKey(key)) {
            return null;
        }
        Object value = jobDataMap.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return Long.parseLong(stringValue);
        }
        return null;
    }

    private static String getString(Map<String, ?> jobDataMap, String key) {
        if (jobDataMap == null || !jobDataMap.containsKey(key)) {
            return null;
        }
        Object value = jobDataMap.get(key);
        return value != null ? String.valueOf(value) : null;
    }

    public static final class Builder {
        private Long executionTenantId;
        private String userId;
        private String username;
        private Long chainId;
        private Long chainRunId;
        private Long chainVersionId;
        private String triggerType;

        private Builder() {}

        public Builder executionTenantId(Long executionTenantId) {
            this.executionTenantId = executionTenantId;
            return this;
        }

        public Builder userId(String userId) {
            this.userId = userId;
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder chainId(Long chainId) {
            this.chainId = chainId;
            return this;
        }

        public Builder chainRunId(Long chainRunId) {
            this.chainRunId = chainRunId;
            return this;
        }

        public Builder chainVersionId(Long chainVersionId) {
            this.chainVersionId = chainVersionId;
            return this;
        }

        public Builder triggerType(String triggerType) {
            this.triggerType = triggerType;
            return this;
        }

        public SchedulingExecutionContext build() {
            return new SchedulingExecutionContext(this);
        }
    }
}
