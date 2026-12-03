package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import java.util.*;
/** Root consent is immutable and separate from each derived older-target control receipt. */
public final class SchedulingCoverBindings {
 private SchedulingCoverBindings(){}
 public static boolean requested(SchedulingTaskInstance instance){return "TASK".equals(instance.getNodeType())&&"COVER".equals(NativeExecutionSnapshotCodec.read(instance.getExecutionSnapshot(),instance.getTaskId()).getTask().getBlockStrategy());}
 public static DelegationAuthority.Binding template(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,SchedulingInstanceResourceResolver resources,long task,Long tenant,long actor){var actual=resources.definition(task,tenant);return binding(registry,actor,tenant,"task:"+task,actual.revision(),actual.hash());}
 public static DelegationAuthority.Binding origin(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,SchedulingInstanceResourceResolver resources,SchedulingTaskInstance instance,long actor){var actual=resources.current(instance.getId(),instance.getTenantId());return binding(registry,actor,instance.getTenantId(),"origin:"+instance.getId(),actual.revision(),actual.hash());}
 public static DelegationAuthority.Binding binding(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,long actor,Long tenant,String id,String revision,String hash){return new DelegationAuthority.Binding(actor,tenant==null?"PLATFORM":"TENANT",tenant,((registry).requireExecutionPoints(switch(String.valueOf((tenant==null))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-cover"),id,revision,hash);}
}
