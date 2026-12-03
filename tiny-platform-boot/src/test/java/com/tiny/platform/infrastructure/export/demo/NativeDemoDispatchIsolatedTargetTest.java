package com.tiny.platform.infrastructure.export.demo;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoDispatchIsolatedTargetTest {
 @Test void refusesBusinessSchemaAndRemoteTargetsBeforeConnecting(){
  for(String name:new String[]{null,"tiny_web","tiny_platform","tp_demo_dispatch_","tp_demo_dispatch_"+"a".repeat(32)+"`"})assertThrows(IllegalArgumentException.class,()->NativeDemoDispatchIsolatedMySqlIT.validateTarget(name,"127.0.0.1"));
  assertThrows(IllegalArgumentException.class,()->NativeDemoDispatchIsolatedMySqlIT.validateTarget("tp_demo_dispatch_"+"a".repeat(32),"remote"));
  assertDoesNotThrow(()->NativeDemoDispatchIsolatedMySqlIT.validateTarget("tp_demo_dispatch_"+"a".repeat(32),"127.0.0.1"));
 }
}
