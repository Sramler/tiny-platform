package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import tools.jackson.databind.*;
/** One native wire protocol. Missing/old/corrupt snapshots are never supplemented from mutable definitions. */
public final class NativeExecutionSnapshotCodec {
    private NativeExecutionSnapshotCodec(){}
    /** A concrete immutable snapshot validation failure, distinct from an arbitrary SecurityException. */
    public static final class Rejected extends SecurityException {
        private Rejected(String message){super(message);}
        private Rejected(String message,RuntimeException cause){super(message,cause);}
    }
    private static final ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(
        tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(131072).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public static SchedulingTaskExecutionSnapshot read(String document,Long taskId){
        if(document==null || document.getBytes(StandardCharsets.UTF_8).length>262144)throw new Rejected("Native execution snapshot exceeds budget or is absent");
        SchedulingTaskExecutionSnapshot snapshot;
        try{snapshot=JSON.readValue(document,SchedulingTaskExecutionSnapshot.class);}
        catch(tools.jackson.core.JacksonException invalid){throw new Rejected("Native execution snapshot is malformed",invalid);}
        if(snapshot==null || !"PBAC_1".equals(snapshot.getProtocol()) || snapshot.getTask()==null || snapshot.getTaskType()==null
            || taskId==null || !Objects.equals(taskId,snapshot.getTask().getTaskId()) || snapshot.getTask().getParams()==null
            || snapshot.getTaskType().getExecutor()==null || snapshot.getTaskType().getExecutor().isBlank())throw new Rejected("Incomplete native PBAC execution snapshot");
        return snapshot;
    }
}
