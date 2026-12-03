package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.infrastructure.scheduling.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeExecutionSnapshotCodecTest {
    private String document(){var task=new SchedulingTask();task.setId(3L);task.setCode("native");task.setName("Native");task.setParams("{}");task.setExecutor("bean");var type=new SchedulingTaskType();type.setExecutor("bean");return new tools.jackson.databind.json.JsonMapper().writeValueAsString(SchedulingTaskExecutionSnapshot.from(task,type));}
    @Test void originalNativeTaskSnapshotIsTheOnlyAcceptedProtocol(){assertEquals("bean",NativeExecutionSnapshotCodec.read(document(),3L).getTaskType().getExecutor());}
    @Test void legacyMissingProtocolAndDifferentTaskAreRejected(){String nativeJson=document();var mapper=new tools.jackson.databind.json.JsonMapper();var old=(tools.jackson.databind.node.ObjectNode)mapper.readTree(nativeJson);old.remove("protocol");assertThrows(SecurityException.class,()->NativeExecutionSnapshotCodec.read(mapper.writeValueAsString(old),3L));assertThrows(SecurityException.class,()->NativeExecutionSnapshotCodec.read(nativeJson,4L));}
    @Test void unknownFieldsDuplicateFieldsAndTrailingJsonAreRejected(){String input=document();assertThrows(RuntimeException.class,()->NativeExecutionSnapshotCodec.read(input.substring(0,input.length()-1)+",\"actorId\":7}",3L));assertThrows(RuntimeException.class,()->NativeExecutionSnapshotCodec.read("{\"protocol\":\"PBAC_1\","+input.substring(1),3L));assertThrows(RuntimeException.class,()->NativeExecutionSnapshotCodec.read(input+"{}",3L));}
}
