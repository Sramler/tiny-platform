package com.tiny.platform.infrastructure.scheduling.controller;

import com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeCommands;
import org.springframework.web.bind.annotation.*;

/** Exact commands only; application PEP and durable receipts are owned by the transaction service. */
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
@RequestMapping("/scheduling")
public final class SchedulingRuntimeCommandController {
    private final SchedulingRuntimeCommands commands;
    public SchedulingRuntimeCommandController(SchedulingRuntimeCommands commands){this.commands=commands;}
    @PostMapping("/task/{id}/trigger") public JdbcSchedulingRuntimeCommands.Result triggerTask(@PathVariable long id,@RequestBody String input){return commands.execute("task-trigger",id,null,null,input);}
    @PostMapping("/chain/{chainId}/trigger") public JdbcSchedulingRuntimeCommands.Result triggerChain(@PathVariable long chainId,@RequestBody String input){return commands.execute("chain-trigger",chainId,null,null,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/stop") public JdbcSchedulingRuntimeCommands.Result stopRun(@PathVariable long chainId,@PathVariable long runId,@RequestBody String input){return commands.execute("run-stop",chainId,runId,null,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/retry") public JdbcSchedulingRuntimeCommands.Result retryRun(@PathVariable long chainId,@PathVariable long runId,@RequestBody String input){return commands.execute("run-retry",chainId,runId,null,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/node/{nodeId}/trigger") public JdbcSchedulingRuntimeCommands.Result triggerNode(@PathVariable long chainId,@PathVariable long runId,@PathVariable long nodeId,@RequestBody String input){return commands.execute("node-trigger",chainId,runId,nodeId,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/node/{nodeId}/retry") public JdbcSchedulingRuntimeCommands.Result retryNode(@PathVariable long chainId,@PathVariable long runId,@PathVariable long nodeId,@RequestBody String input){return commands.execute("node-retry",chainId,runId,nodeId,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/node/{nodeId}/pause") public JdbcSchedulingRuntimeCommands.Result pauseNode(@PathVariable long chainId,@PathVariable long runId,@PathVariable long nodeId,@RequestBody String input){return commands.execute("node-pause",chainId,runId,nodeId,input);}
    @PostMapping("/chain/{chainId}/run/{runId}/node/{nodeId}/resume") public JdbcSchedulingRuntimeCommands.Result resumeNode(@PathVariable long chainId,@PathVariable long runId,@PathVariable long nodeId,@RequestBody String input){return commands.execute("node-resume",chainId,runId,nodeId,input);}
    @ExceptionHandler({IllegalArgumentException.class,tools.jackson.core.JacksonException.class})
    public org.springframework.http.ResponseEntity<java.util.Map<String,String>> invalid(RuntimeException failure){return org.springframework.http.ResponseEntity.badRequest().body(java.util.Map.of("error","invalid_runtime_command","message","Malformed runtime command"));}

}
