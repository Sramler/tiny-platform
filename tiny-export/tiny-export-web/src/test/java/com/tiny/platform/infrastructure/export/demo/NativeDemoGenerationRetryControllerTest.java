package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;
class NativeDemoGenerationRetryControllerTest {
 @Test void exactRevisionsReachIndependentPortAndDuplicateIsConflict(){
  var port=mock(NativeDemoGenerationRetry.class);var controller=new NativeDemoGenerationRetryController(port);UUID job=UUID.randomUUID(),command=UUID.randomUUID();
  controller.retry(job.toString(),new NativeDemoGenerationRetryController.Request(command.toString(),"3","5"));
  verify(port).retry(job,new NativeDemoGenerationRetry.Command(command,"3","5"));
  assertEquals(409,controller.conflict().getStatusCode().value());
  assertThrows(IllegalArgumentException.class,()->controller.retry("bad",new NativeDemoGenerationRetryController.Request(command.toString(),"3","5")));
  assertThrows(IllegalArgumentException.class,()->new NativeDemoGenerationRetryController.Request(command.toString(),"3","5").unknown("endsAt","later"));
 }
}
