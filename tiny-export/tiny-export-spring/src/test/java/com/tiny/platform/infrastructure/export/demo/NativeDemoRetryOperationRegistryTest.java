package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.authorization.contracts.ExportOperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoRetryOperationRegistryTest {
 @Test void tenantAndPlatformRetryMaterializeAsIndependentPermissions(){
  var module=new ExportOperationContracts().modules().stream().filter(m->m.id().equals("native-demo-generation-control")).findFirst().orElseThrow();
  assertEquals(2,module.operations().size());
  var definitions=module.operations().stream().map(c->{assertEquals(1,c.executionPoints().size());String point=c.executionPoints().iterator().next();return new OperationRegistry.Operation(point.endsWith("platform")?"platform:demo:generation:retry":"demo:generation:retry",c.resourceType(),c.executionPoints(),c.attributeSchema());}).toList();
  var registry=new OperationRegistry(definitions);
  assertDoesNotThrow(()->ExecutionContract.materialize(module,registry));
  assertEquals("platform:demo:generation:retry",registry.requireExecutionPoints(Set.of("demo.generation.retry.platform")).action());
  assertEquals("demo:generation:retry",registry.requireExecutionPoints(Set.of("demo.generation.retry.tenant")).action());
  assertThrows(IllegalArgumentException.class,()->registry.requireExecutionPoints(Set.of("demo.generation.retry.platform","demo.generation.retry.tenant")));
 }
}
