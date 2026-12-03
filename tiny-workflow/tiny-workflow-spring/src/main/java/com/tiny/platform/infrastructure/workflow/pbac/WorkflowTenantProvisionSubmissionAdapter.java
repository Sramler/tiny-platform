package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.tenantmanagement.application.TenantProvisionSubmission;
import com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService;
import com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService;
import com.tiny.platform.workflow.api.ProcessEngineService;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** HTTP submission reaches the same final START PEP and original receipt as the registered workflow entry. */
@Component
@ConditionalOnProperty(prefix="camunda.bpm",name="enabled",havingValue="true",matchIfMissing=true)
public final class WorkflowTenantProvisionSubmissionAdapter implements TenantProvisionSubmission {
    private static final String KEY="platform_tenant_onboarding";
    private static final Set<String> INPUT_FIELDS=Set.of("requestId","requestTitle","requestReason","tenantCode","tenantName","planCode","maxUsers","maxStorageGb","initialAdminUsername","initialAdminPassword","initialAdminConfirmPassword","templateAssetId","templateVersion","templateSha256");
    private final ProcessEngineService engine;private final WorkflowBusinessRequestService requests;private final PlatformWorkflowBusinessDataValidationService validator;
    public WorkflowTenantProvisionSubmissionAdapter(ProcessEngineService engine,WorkflowBusinessRequestService requests,PlatformWorkflowBusinessDataValidationService validator){this.engine=engine;this.requests=requests;this.validator=validator;}
    private static void exact(String requested,String locked){if(!Objects.equals(requested,locked))throw new AccessDeniedException("Confirmed onboarding definition changed");}
    @Override public Prepared prepare(Prepare command){
        if(!INPUT_FIELDS.equals(command.input().keySet()))throw new IllegalArgumentException("Complete fixed native onboarding input required");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        return engine.prepareProcessStart(KEY,context->{exact(command.expectedDefinitionId(),context.processDefinitionId());
            var prepared=requests.prepareInput(KEY,context.processDefinitionId(),command.input());
            var validated=validator.prepareStartVariables(KEY,prepared,authentication);
            var receipt=requests.prepareSubmittedRequest(KEY,context.recordTenantId(),context.processDefinitionId(),validated,authentication);
            return new Prepared(receipt.confirmationId(),receipt.processDefinitionId(),receipt.inputHash(),receipt.scopeType(),receipt.recordTenantId(),receipt.preview());
        });
    }
    @Override public Submitted submit(Commit command){var authentication=SecurityContextHolder.getContext().getAuthentication();
        return engine.executeProcessStart(KEY,execution->{exact(command.expectedDefinitionId(),execution.context().processDefinitionId());
            var confirmed=requests.consumePrepared(KEY,execution.context().recordTenantId(),execution.context().processDefinitionId(),Map.of("confirmationId",command.confirmationId()),authentication);
            var variables=new HashMap<>(confirmed.variables());variables.remove("tpBusinessRequestId");variables.put("tpBusinessRequestId",confirmed.requestId());
            String instance=execution.start(variables);requests.attachProcessInstance(confirmed.requestId(),instance,execution.context().processDefinitionId(),authentication);
            return new Submitted("PENDING_APPROVAL",Long.toString(confirmed.requestId()),instance);
        });
    }
}
