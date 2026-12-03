package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry;
import java.util.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/demo/export-usage/generate")
public final class NativeDemoGenerationRetryController {
 private final NativeDemoGenerationRetry retries;
 public NativeDemoGenerationRetryController(NativeDemoGenerationRetry retries){this.retries=Objects.requireNonNull(retries);}
 public record Request(String commandId,String expectedGenerationRevision,String expectedDispatchRevision){@com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("Unknown retry field");}}
 @PostMapping("/{jobId}/retry") public NativeDemoGenerationRetry.Receipt retry(@PathVariable String jobId,@RequestBody Request request){return retries.retry(uuid(jobId),new NativeDemoGenerationRetry.Command(uuid(request.commandId()),request.expectedGenerationRevision(),request.expectedDispatchRevision()));}
 @ExceptionHandler(NativeDemoGenerationRetry.Conflict.class) public org.springframework.http.ResponseEntity<Map<String,String>> conflict(){return org.springframework.http.ResponseEntity.status(409).body(Map.of("code","RETRY_COMMAND_ALREADY_RECORDED","message","请刷新任务状态后再操作"));}
 private static UUID uuid(String value){if(value==null||!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw new IllegalArgumentException("Canonical UUID required");return UUID.fromString(value);}
}
