package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext;
import java.nio.charset.StandardCharsets;
import java.util.*;
import tools.jackson.databind.*;
/** Canonical invocation is built exclusively from the fixed native instance and original stable subject. */
public final class NativeInvocationBinding {
 private NativeInvocationBinding(){}
 private static final ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(131072).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 public static SchedulingExecutionContext context(SchedulingTaskInstance instance,SchedulingExecutionContext proposed){
  Long actor=instance.getAuthorizationSubjectId();if(actor==null||actor<=0||proposed==null)throw new SecurityException("Native invocation requires original actor and precise context");
  String stable=actor.toString();
  if(!Objects.equals(instance.getTenantId(),proposed.getExecutionTenantId())||!Objects.equals(instance.getChainId(),proposed.getChainId())||!Objects.equals(instance.getChainRunId(),proposed.getChainRunId())||!Objects.equals(instance.getChainVersionId(),proposed.getChainVersionId())
    ||proposed.getUserId()!=null&&!stable.equals(proposed.getUserId())||proposed.getUsername()!=null&&!stable.equals(proposed.getUsername())
    ||proposed.getTriggerType()!=null&&!Objects.equals(instance.getTriggerType(),proposed.getTriggerType()))throw new SecurityException("Invocation context differs from fixed native instance");
  return SchedulingExecutionContext.builder().executionTenantId(instance.getTenantId()).chainId(instance.getChainId()).chainRunId(instance.getChainRunId()).chainVersionId(instance.getChainVersionId()).userId(stable).username(stable).triggerType(instance.getTriggerType()).build();
 }
 public static String executor(SchedulingTaskInstance instance){return NativeExecutionSnapshotCodec.read(instance.getExecutionSnapshot(),instance.getTaskId()).getTaskType().getExecutor();}
 public static Map<String,Object> params(SchedulingTaskInstance instance){
  var snapshot=NativeExecutionSnapshotCodec.read(instance.getExecutionSnapshot(),instance.getTaskId());
  var merged=new LinkedHashMap<String,Object>(map(snapshot.getTask().getParams()));merged.putAll(map(instance.getParams()));return Collections.unmodifiableMap(merged);
 }
 public static Map<String,Object> params(SchedulingTaskInstance instance,Map<String,Object> proposed){
  var fixed=params(instance);if(proposed==null||!JSON.valueToTree(fixed).equals(JSON.valueToTree(proposed)))throw new SecurityException("Handler parameters differ from fixed native business input");return fixed;
 }
 @SuppressWarnings("unchecked") private static Map<String,Object> map(String document){
  if(document==null||document.getBytes(StandardCharsets.UTF_8).length>262144)throw new SecurityException("Native business input absent or exceeds budget");
  var tree=JSON.readTree(document);if(!tree.isObject())throw new SecurityException("Native business parameters must be an object");return JSON.convertValue(tree,Map.class);
 }
}
