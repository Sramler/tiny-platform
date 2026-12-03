package com.tiny.platform.infrastructure.scheduling.controller;

import com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations;
import com.tiny.platform.infrastructure.scheduling.service.ChainRunControlOperations;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** DRAIN acceptance remains distinct from completion; authority belongs to the final application port. */
@RestController
@RequestMapping("/platform/scheduling/chain/{chainId}/run/{runId}/control")
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public class PlatformChainRunControlController {
    private final ChainRunControlOperations operations;
    public PlatformChainRunControlController(ChainRunControlOperations operations){this.operations=operations;}
    @GetMapping public ResponseEntity<JdbcChainRunControlOperations.View> get(@PathVariable long chainId,@PathVariable long runId){return ResponseEntity.ok().header("Cache-Control","no-store").body(operations.readPlatform(chainId,runId));}
    @PostMapping("/pause") public ResponseEntity<JdbcChainRunControlOperations.View> pause(@PathVariable long chainId,@PathVariable long runId,@RequestBody Map<String,Object> body){return command(chainId,runId,"pause",body);}
    @PostMapping("/resume") public ResponseEntity<JdbcChainRunControlOperations.View> resume(@PathVariable long chainId,@PathVariable long runId,@RequestBody Map<String,Object> body){return command(chainId,runId,"resume",body);}
    private ResponseEntity<JdbcChainRunControlOperations.View> command(long chain,long run,String verb,Map<String,Object> body){
        JdbcChainRunControlOperations.Input input;
        try{if(body==null||!body.keySet().equals(Set.of("commandId","expectedVersion","reason"))||body.values().stream().anyMatch(v->!(v instanceof String)))throw new IllegalArgumentException("Explicit string command fields required");input=new JdbcChainRunControlOperations.Input((String)body.get("commandId"),(String)body.get("expectedVersion"),(String)body.get("reason"));}catch(IllegalArgumentException invalid){throw new InvalidCommand(invalid.getMessage());}
        return ResponseEntity.accepted().header("Cache-Control","no-store").body(operations.commandPlatform(chain,run,verb,input));
    }
    private static final class InvalidCommand extends RuntimeException{InvalidCommand(String message){super(message);}}
    @ExceptionHandler(InvalidCommand.class) ResponseEntity<Map<String,String>> invalid(InvalidCommand invalid){return ResponseEntity.badRequest().body(Map.of("error","invalid_run_control","message",invalid.getMessage()));}
}
