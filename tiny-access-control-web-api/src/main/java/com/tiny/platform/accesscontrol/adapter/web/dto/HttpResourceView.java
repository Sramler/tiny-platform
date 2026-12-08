package com.tiny.platform.accesscontrol.adapter.web.dto;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadDependency;
import java.util.List;
/** Read-only code contract. It is neither an authorization decision nor writable carrier requirements. */
public record HttpResourceView(String status,String bindingId,String scope,String tenantExecutionPoint,
        String platformExecutionPoint,String resourceExpression,String credentialAdmission,boolean attributesAvailable,List<Variant> variants) {
    public record Variant(String bindingId,String method,String template,String scope,String tenantExecutionPoint,String platformExecutionPoint,String resourceExpression,String credentialAdmission,
            OperationAttributes tenantOperation,OperationAttributes platformOperation,List<ExecutionCommand> executionCommands) {
        public Variant { executionCommands=List.copyOf(executionCommands); }
        public Variant(String bindingId,String method,String template,String scope,String tenantExecutionPoint,String platformExecutionPoint,String resourceExpression,String credentialAdmission,
                OperationAttributes tenantOperation,OperationAttributes platformOperation) {
            this(bindingId,method,template,scope,tenantExecutionPoint,platformExecutionPoint,resourceExpression,credentialAdmission,tenantOperation,platformOperation,List.of());
        }
        public List<OperationAttributes> operations(String activeScope) {
            if(!activeScope.equals(scope)&&!"PLATFORM_OR_TENANT".equals(scope))return List.of();
            if(!executionCommands.isEmpty())return executionCommands.stream().map(c->"PLATFORM".equals(activeScope)?c.platformOperation():c.tenantOperation()).filter(java.util.Objects::nonNull).toList();
            var operation="PLATFORM".equals(activeScope)?platformOperation:tenantOperation;
            return operation==null?List.of():List.of(operation);
        }
    }
    public record ExecutionCommand(String commandKey,OperationAttributes tenantOperation,OperationAttributes platformOperation) {}
    /** Direct entry declaration only: composite commands may perform additional final checks. */
    public record OperationAttributes(String status,String executionPoint,String action,String resourceType,
            List<Attribute> attributes,String coverage,List<WorkloadDependency> workloadDependencies) {
        public OperationAttributes {
            attributes=List.copyOf(attributes);
            workloadDependencies=List.copyOf(workloadDependencies);
        }
        public OperationAttributes(String status,String executionPoint,String action,String resourceType,List<Attribute> attributes,String coverage) {
            this(status,executionPoint,action,resourceType,attributes,coverage,List.of());
        }
        public static OperationAttributes unavailable(String status,String executionPoint) {
            return new OperationAttributes(status,executionPoint,null,null,List.of(),"DIRECT_ENTRY_ONLY");
        }
    }
    public record Attribute(String namespace,String name,String type) {}
    public HttpResourceView {variants=List.copyOf(variants);}
    public HttpResourceView(String status,String bindingId,String scope,String tenantExecutionPoint,String platformExecutionPoint,String resourceExpression,String credentialAdmission,boolean attributesAvailable){this(status,bindingId,scope,tenantExecutionPoint,platformExecutionPoint,resourceExpression,credentialAdmission,attributesAvailable,List.of());}
    public static HttpResourceView unavailable(String status){return new HttpResourceView(status,null,null,null,null,null,null,false);}
}
