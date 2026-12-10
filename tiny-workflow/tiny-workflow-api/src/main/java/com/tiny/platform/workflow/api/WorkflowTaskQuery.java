package com.tiny.platform.workflow.api;

/**
 * Search intent only; identity and tenant are always resolved by the application PEP.
 *
 * <p>{@code view} selects which inbox the caller asks for:
 * <ul>
 *   <li>{@code shared} — the candidate pool: unassigned tasks this actor may claim;</li>
 *   <li>{@code mine} — tasks already assigned to this actor;</li>
 *   <li>{@code mixed} — both, which is what the legacy {@code status=assigned + assignee=self}
 *       combination has always returned.</li>
 * </ul>
 * A null {@code view} keeps the legacy inference untouched, so existing callers and
 * collections keep their exact previous behaviour.
 */
public record WorkflowTaskQuery(String name, String processInstanceId, String assignee, String status,
                                int page, int size, String view) {
    /** Legacy six-argument shape; identical to passing a null view. */
    public WorkflowTaskQuery(String name, String processInstanceId, String assignee, String status, int page, int size) {
        this(name, processInstanceId, assignee, status, page, size, null);
    }

    public WorkflowTaskQuery {
        name = text(name, 255); processInstanceId = text(processInstanceId, 64); assignee = text(assignee, 64);
        status = text(status, 16);
        view = text(view, 16);
        if (status != null && !status.equals("assigned") && !status.equals("unassigned")) {
            throw new IllegalArgumentException("Only active task assignment status is supported");
        }
        if (view != null && !view.equals("shared") && !view.equals("mine") && !view.equals("mixed")) {
            throw new IllegalArgumentException("Only shared, mine or mixed task view is supported");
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
