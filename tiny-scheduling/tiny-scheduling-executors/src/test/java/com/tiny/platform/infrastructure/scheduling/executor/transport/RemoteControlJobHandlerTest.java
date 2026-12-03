package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.*;
import static com.tiny.platform.infrastructure.scheduling.service.JobHandler.*;
import static org.junit.jupiter.api.Assertions.*;

/** 三种远端模式共用控制契约；不将适配器测试冒充真实远端业务验收。 */
class RemoteControlJobHandlerTest {
    @ParameterizedTest @EnumSource(value=Mode.class,names={"SHELL","HTTP","GRPC"})
    void synchronousCheckpointExitRequiresExplicitControlCapability(Mode mode) {
        var execution=new RemoteJobHandler(new Capabilities(mode,ResultMode.SYNC,true,false),Set.of("PLATFORM"),
                request->new Observation(Phase.PAUSED,"remote-12",null,null),parameters->{});
        assertThrows(IllegalStateException.class,()->execution.submit(invocation(1,"digest"),Map.of()));
        var controlled=new RemoteControlJobHandler(execution,request->{throw new AssertionError("no control I/O");},
                new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,true,"v1",TerminationMode.NONE,ConfirmationMode.QUERY),Map::of);
        assertThrows(JobPausedException.class,()->controlled.submit(invocation(1,"digest"),Map.of()));
    }
    private final Command command=new Command(UUID.randomUUID(),new ExecutionIdentity(12L,2,3,null),
            Action.RESUME,1,Instant.parse("2099-01-01T00:00:00Z"),"验收恢复");
    private final Checkpoint checkpoint=new Checkpoint("checkpoint-12","v1","digest");
    private Invocation invocation(long epoch,String digest) {
        return new Invocation(12L,2,SchedulingExecutionContext.builder().build(),"private-token",epoch,digest);
    }
    private RemoteControlJobHandler handler(Mode mode,JobControlExchange exchange) {
        var execution=new RemoteJobHandler(new Capabilities(mode,ResultMode.CALLBACK,true,true),Set.of("PLATFORM"),
                request->Observation.accepted("remote-12"),parameters->{});
        return new RemoteControlJobHandler(execution,exchange,new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,
                true,"v1",TerminationMode.REMOTE_CONFIRMED,ConfirmationMode.QUERY),Map::of);
    }
    @ParameterizedTest @EnumSource(value=Mode.class,names={"SHELL","HTTP","GRPC"})
    void resumeCarriesNewEpochAndCredentialWithoutLeakingBusinessMetadata(Mode mode) throws Exception {
        var seen=new AtomicReference<JobControlExchange.Request>();
        var handler=handler(mode,request->{seen.set(request);return new ControlObservation(command.commandId(),
                command.execution(),ControlPhase.RESUMED,null,"receipt");});
        assertEquals(ControlPhase.RESUMED,handler.resume(command,invocation(3,"digest"),checkpoint).phase());
        assertEquals("job:12:2:epoch:3",seen.get().resume().idempotencyKey());
        assertEquals(3L,seen.get().resume().context().get("executionEpoch"));
        assertEquals(Map.of(),seen.get().resume().parameters());
        assertFalse(seen.get().toString().contains("private-token"));
    }
    @ParameterizedTest @EnumSource(value=Mode.class,names={"SHELL","HTTP","GRPC"})
    void staleEpochAndChangedInputNeverReachRemoteExecutor(Mode mode) {
        var handler=handler(mode,request->{fail("无效恢复不得派发");return null;});
        assertThrows(SecurityException.class,()->handler.resume(command,invocation(2,"digest"),checkpoint));
        assertThrows(SecurityException.class,()->handler.resume(command,invocation(3,"other"),checkpoint));
    }
    @ParameterizedTest @EnumSource(value=Mode.class,names={"SHELL","HTTP","GRPC"})
    void staleRemoteReceiptCannotConfirmResume(Mode mode) {
        var handler=handler(mode,request->new ControlObservation(command.commandId(),new ExecutionIdentity(12L,2,2,null),
                ControlPhase.RESUMED,null,"receipt"));
        assertThrows(SecurityException.class,()->handler.resume(command,invocation(3,"digest"),checkpoint));
    }
}
