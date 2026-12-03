package com.tiny.platform.workflow.api;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Domain-owned contribution. Unknown families and duplicate contributions are never silently selected. */
public interface WorkflowBusinessDomainAdapter {
    Set<String> processKeys();
    List<DelegationAuthority.Binding> bindings(WorkflowBusinessDomainCommands.Submission submission);
    Map<String,Object> execute(WorkflowBusinessDomainCommands.Command command);
}
