package com.tiny.platform.workflow.api;

/** Search intent only; identity and tenant are always resolved by the application PEP. */
public record WorkflowTaskQuery(String name, String processInstanceId, String assignee, String status, int page, int size) {
    public WorkflowTaskQuery {
        name = text(name, 255); processInstanceId = text(processInstanceId, 64); assignee = text(assignee, 64);
        status = text(status, 16);
        if (status != null && !status.equals("assigned") && !status.equals("unassigned")) {
            throw new IllegalArgumentException("Only active task assignment status is supported");
        }
        if (page < 0 || page > 100_000 || size < 1 || size > 200) throw new IllegalArgumentException("Invalid task page budget");
    }
    private static String text(String value, int max) {
        if (value == null || value.isBlank()) return null;
        value = value.strip();
        if (value.length() > max) throw new IllegalArgumentException("Task filter exceeds length limit");
        return value;
    }
}
