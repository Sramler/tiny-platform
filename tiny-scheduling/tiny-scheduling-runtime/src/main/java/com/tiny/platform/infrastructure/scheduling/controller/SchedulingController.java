package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
/** Runtime rows are filtered by current PBAC before pagination and body transfer. */
@RestController
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
@RequestMapping("/scheduling")
public class SchedulingController {
 private final SchedulingRuntimeQueries queries;
 public SchedulingController(SchedulingRuntimeQueries queries){this.queries=queries;}
 @GetMapping("/task/{id}/runs") public SchedulingRuntimeQueries.Page listTaskRuns(@PathVariable String id,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return queries.instances(new SchedulingRuntimeQueries.Instances(id,null,null,null,null,null,null,null,null),page,size);}
 @GetMapping({"/chain/{chainId}/runs","/chain/runs"}) public SchedulingRuntimeQueries.Page getChainRuns(@PathVariable(required=false)String chainId,@RequestParam(required=false)String status,@RequestParam(required=false)String triggerType,@RequestParam(required=false)String runNo,@RequestParam(required=false)String startTimeFrom,@RequestParam(required=false)String startTimeTo,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return queries.runs(new SchedulingRuntimeQueries.Runs(chainId,status,triggerType,runNo,startTimeFrom,startTimeTo),page,size);}
 @GetMapping("/chain/{chainId}/run/{runId}") public Map<String,Object> getChainRun(@PathVariable String chainId,@PathVariable String runId){return queries.run(chainId,runId);}
 @GetMapping("/chain/{chainId}/run/{runId}/nodes") public SchedulingRuntimeQueries.Page getChainRunNodes(@PathVariable String chainId,@PathVariable String runId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="200")int size){return queries.instances(new SchedulingRuntimeQueries.Instances(null,chainId,runId,null,null,null,null,null,null),page,size);}
 @GetMapping("/chain/{chainId}/run/{runId}/node/{nodeId}") public Map<String,Object> getChainRunNode(@PathVariable String chainId,@PathVariable String runId,@PathVariable String nodeId){return queries.instance(chainId,runId,nodeId);}
 @GetMapping("/chain/{chainId}/stats") public Map<String,Object> getChainStats(@PathVariable String chainId){return queries.stats(chainId);}
 @GetMapping("/execution-log") public SchedulingRuntimeQueries.Page executionLogs(@RequestParam(required=false)String taskId,@RequestParam(required=false)String chainId,@RequestParam(required=false)String status,@RequestParam(required=false)String mode,@RequestParam(required=false)String worker,@RequestParam(required=false)String source,@RequestParam(required=false)String from,@RequestParam(required=false)String to,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return queries.instances(new SchedulingRuntimeQueries.Instances(taskId,chainId,null,status,mode,worker,source,from,to),page,size);}
 @GetMapping({"/execution-log/{instanceId}","/task-instance/{instanceId}/log"}) public Map<String,Object> executionLog(@PathVariable String instanceId,@RequestParam(required=false)Integer attempt,@RequestParam(defaultValue="0")long after){return queries.log(instanceId,attempt,after);}
 @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST) public Map<String,String> invalid(IllegalArgumentException ignored){return Map.of("error","Invalid runtime query");}
}
