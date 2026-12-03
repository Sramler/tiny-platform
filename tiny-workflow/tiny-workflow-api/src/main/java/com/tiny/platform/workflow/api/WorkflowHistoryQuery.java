package com.tiny.platform.workflow.api;

/** Historical process identity is a narrowing filter, never proof of access. */
public record WorkflowHistoryQuery(String processInstanceId, String processKey, Boolean ended, int page, int size) {
    public WorkflowHistoryQuery {
        processInstanceId = text(processInstanceId, 64); processKey = text(processKey, 255);
        if (page < 0 || page > 100_000 || size < 1 || size > 200) throw new IllegalArgumentException("Invalid history page budget");
    }
    private static String text(String value, int max) {
        if (value == null || value.isBlank()) return null;
        value = value.strip();
        if (value.length() > max) throw new IllegalArgumentException("History filter exceeds length limit");
        return value;
    }
}
