package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.*;
public interface SchedulingRuntimeQueries {
 record Page(List<Map<String,Object>> content,String totalElements,int number,int size){}
 record Runs(String chainId,String status,String triggerType,String runNo,String from,String to){}
 record Instances(String taskId,String chainId,String runId,String status,String mode,String worker,String source,String from,String to){}
 Page runs(Runs filter,int page,int size);
 Page instances(Instances filter,int page,int size);
 Map<String,Object> run(String chainId,String runId);
 Map<String,Object> instance(String chainId,String runId,String instanceId);
 Map<String,Object> stats(String chainId);
 <T> T withLogAccess(String instanceId,java.util.function.Supplier<T> operation);
 Map<String,Object> log(String instanceId,Integer attempt,long after);
}
