package com.tiny.platform.application.controller.idempotent.controller;

import com.tiny.platform.application.idempotent.pbac.*;
import com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind;
import com.tiny.platform.infrastructure.idempotent.console.dto.IdempotentPage;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/console")
@ConditionalOnWebApplication
@ConditionalOnExpression("${tiny.idempotent.enabled:true} and '${tiny.idempotent.store:database}' == 'database'")
public class IdempotentConsoleController {
    private final PbacIdempotentConsole console;
    public IdempotentConsoleController(PbacIdempotentConsole console){this.console=console;}
    @GetMapping("/rules") public IdempotentPage<Map<String,Object>> getRules(@RequestParam(required=false)String scene,@RequestParam(required=false)String bizCode,
            @RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return console.list(Kind.RULE,page,size,scene,bizCode,null,null);}
    @PostMapping("/rules") public Map<String,Long> createRule(@RequestBody IdempotentConsoleCommands.Rule command){return Map.of("id",console.createRule(command));}
    @PutMapping("/rules/{id}") public ResponseEntity<Void> updateRule(@PathVariable long id,@RequestBody IdempotentConsoleCommands.Rule command){console.updateRule(id,command);return ResponseEntity.noContent().build();}
    @DeleteMapping("/rules/{id}") public ResponseEntity<Void> deleteRule(@PathVariable long id){console.deleteRule(id);return ResponseEntity.noContent().build();}
    @PostMapping("/rules/enable") public ResponseEntity<Void> enableRules(@RequestBody IdempotentConsoleCommands.Batch command){console.status(command,true);return ResponseEntity.noContent().build();}
    @PostMapping("/rules/disable") public ResponseEntity<Void> disableRules(@RequestBody IdempotentConsoleCommands.Batch command){console.status(command,false);return ResponseEntity.noContent().build();}
    @GetMapping("/records") public IdempotentPage<Map<String,Object>> getRecords(@RequestParam(required=false)String key,@RequestParam(required=false)String status,
            @RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return console.list(Kind.RECORD,page,size,null,null,key,status);}
    @PostMapping("/records/retry") public ResponseEntity<Void> retryRecord(@RequestBody IdempotentConsoleCommands.Retry command){console.retry(command);return ResponseEntity.noContent().build();}
    @GetMapping("/blacklist") public IdempotentPage<Map<String,Object>> getBlacklist(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return console.list(Kind.BLACKLIST,page,size);}
    @PostMapping("/blacklist") public Map<String,Long> addBlacklist(@RequestBody IdempotentConsoleCommands.Blacklist command){return Map.of("id",console.createBlacklist(command));}
    @DeleteMapping("/blacklist/{id}") public ResponseEntity<Void> deleteBlacklist(@PathVariable long id){console.deleteBlacklist(id);return ResponseEntity.noContent().build();}
    @ExceptionHandler(IllegalArgumentException.class)
    public org.springframework.http.ProblemDetail invalidCommand(IllegalArgumentException error) {
        return org.springframework.http.ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatus.BAD_REQUEST,"请求参数无效");
    }

}
