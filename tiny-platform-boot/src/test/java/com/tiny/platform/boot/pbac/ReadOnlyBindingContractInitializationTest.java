package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.export.pbac.NativeExportDatasetCatalog;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** No application, SQL or credentials: class initialization must use each read operation's exact schema. */
class ReadOnlyBindingContractInitializationTest {
    private void assertBindings(String className,String executionPoint) throws Exception {
        var type=Class.forName(className,true,getClass().getClassLoader());
        var field=type.getDeclaredField("BINDINGS");field.setAccessible(true);
        var bindings=(SqlPolicyQueryCompiler.Bindings)field.get(null);
        assertEquals(OperationContracts.requireExecutionPoint(executionPoint).attributeSchema(),bindings.schema());
        assertFalse(bindings.columns().isEmpty());
        bindings.columns().keySet().forEach(attribute->{
            assertEquals(PolicyModel.Namespace.RESOURCE,attribute.namespace());
            assertTrue(bindings.schema().attributes().containsKey(attribute));
        });
    }
    @Test void workflowDeploymentReadBindingsInitializeAgainstListNotCreateSchema() throws Exception {
        assertBindings("com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentQueryExecutor","workflow-deployment.list");
        assertFalse(OperationContracts.requireExecutionPoint("workflow-deployment.create").attributeSchema().attributes()
            .containsKey(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")));
    }
    @Test void workflowDefinitionReadBindingsDoNotUseArtifactSchema() throws Exception {
        assertBindings("com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionQueryExecutor","workflow-definition.list");
    }
    @Test void workflowModelReadBindingsInitializeAgainstListNotWriteSchema() throws Exception {
        assertBindings("com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelQueryExecutor","workflow-model.list");
        assertNotEquals(OperationContracts.requireExecutionPoint("workflow-model.create").attributeSchema(),
            OperationContracts.requireExecutionPoint("workflow-model.list").attributeSchema());
    }
    @Test void nativeExportDatasetsKeepExactScopeSpecificRowSchemas() {
        var catalog=new NativeExportDatasetCatalog();
        for(boolean platform:new boolean[]{false,true}) {
            String scope=platform?"platform":"tenant";
            for(var mapping:Map.of("user","user-row","demo_export_usage","usage-row").entrySet()) {
                var dataset=catalog.require(mapping.getKey(),platform);
                assertEquals(OperationContracts.requireExecutionPoint("export.native."+scope+"."+mapping.getValue()).attributeSchema(),dataset.schema());
                assertDoesNotThrow(()->new SqlPolicyQueryCompiler.Bindings(dataset.scopeColumn(),dataset.factColumns(),dataset.schema()));
            }
        }
        var platform=catalog.require("user",true).schema();
        var tenant=catalog.require("user",false).schema();
        var enabled=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled");
        var membership=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipId");
        assertEquals(AttributeSchema.Type.FLAG,platform.attributes().get(enabled));
        assertFalse(tenant.attributes().containsKey(enabled));
        assertFalse(platform.attributes().containsKey(membership));
        assertEquals(AttributeSchema.Type.TEXT,tenant.attributes().get(membership));
    }
}
