package com.tiny.platform.workflow.api;

/** Search intent; identity and tenant are resolved exclusively by the application boundary. */
public record WorkflowInstanceQuery(String instanceId, String processKey, String state, int page, int size) {
    public WorkflowInstanceQuery {
        instanceId = text(instanceId, 64); processKey = text(processKey, 255); state = text(state, 16);
        if (state != null && !state.equals("active") && !state.equals("suspended")) {
            throw new IllegalArgumentException("Unsupported runtime instance state");
        }
        if (page < 0 || page > 100_000 || size < 1 || size > 200) throw new IllegalArgumentException("Invalid instance page budget");
    }
    private static String text(String value, int max) {
        if (value == null || value.isBlank()) return null;
        value = value.strip();
        if (value.length() > max) throw new IllegalArgumentException("Instance filter exceeds length limit");
        return value;
    }
}
