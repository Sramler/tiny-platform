package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static com.tiny.platform.infrastructure.scheduling.service.JobHandler.*;
import static com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** BEAN 适配契约测试，不把 mock 控制确认当作数据库/运行时协调器验收。 */
class BeanJobHandlerTest {
    private final Invocation invocation=new Invocation(12L,2,SchedulingExecutionContext.builder().build(),"test-callback-token",3,"digest");
    private final ExecutionIdentity identity=new ExecutionIdentity(12L,2,3,null);
    private Command command(Action action) {
        return new Command(UUID.fromString("00000000-0000-0000-0000-000000000012"),identity,action,1,
                Instant.parse("2099-01-01T00:00:00Z"),"test");
    }
    private JobControlHandler delegate(ResultMode mode) {
        var delegate=mock(JobControlHandler.class);
        when(delegate.capabilities()).thenReturn(new Capabilities(Mode.BEAN,mode,true,true));
        when(delegate.allowedScopes()).thenReturn(Set.of("PLATFORM"));
        when(delegate.controlCapabilities()).thenReturn(new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,true,"v1",
                TerminationMode.COOPERATIVE_CANCEL,ConfirmationMode.QUERY));
        return delegate;
    }
    private BeanJobHandler wrap(JobHandler delegate) { return new BeanJobHandler(Set.of("PLATFORM"),p->{},delegate); }
    private ControlObservation observation(Command command,ControlPhase phase,Checkpoint checkpoint) {
        return new ControlObservation(command.commandId(),command.execution(),phase,checkpoint,
                Set.of(ControlPhase.PAUSED,ControlPhase.RESUMED,ControlPhase.TERMINATED).contains(phase)?"receipt":null);
    }
    @Test void asynchronousSubmissionAndPollingPreserveBusinessIdentity() throws Exception {
        var delegate=delegate(ResultMode.POLL);
        when(delegate.submit(invocation,Map.of())).thenReturn(Observation.accepted("job12"));
        when(delegate.query(12L,2,null,"job12")).thenReturn(new Observation(Phase.SUCCESS,"job12",100,null));
        var handler=wrap(delegate);
        assertEquals(Phase.ACCEPTED,handler.submit(invocation,Map.of()).phase());
        assertEquals(100,handler.query(12L,2,null,"job12").result());
    }
    @Test void callbackCanUsePlatformFacadeWithoutExposingTokenInResult() throws Exception {
        var callback=mock(JobResultCallback.class);
        when(callback.callback(eq(12L),eq(2),isNull(),eq("test-callback-token"),any())).thenReturn(true);
        JobHandler delegate=new JobHandler() {
            public Capabilities capabilities() {return new Capabilities(Mode.BEAN,ResultMode.CALLBACK,false,false);}
            public Observation submit(Invocation input,Map<String,Object> params) {
                assertTrue(callback.callback(input.instanceId(),input.attempt(),input.context().getExecutionTenantId(),
                        input.callbackToken(),new Observation(Phase.SUCCESS,"job12",100,null)));
                return Observation.accepted("job12");
            }
        };
        assertEquals(Phase.ACCEPTED,wrap(delegate).submit(invocation,Map.of()).phase());
        verify(callback).callback(eq(12L),eq(2),isNull(),eq("test-callback-token"),any());
    }
    @Test void callbackWithoutCredentialFailsBeforeSubmission() throws Exception {
        var delegate=delegate(ResultMode.CALLBACK);
        assertThrows(IllegalArgumentException.class,()->wrap(delegate).submit(new Invocation(12L,2,invocation.context(),null),Map.of()));
        verify(delegate,never()).submit(any(),any());
    }
    @Test void cancellationAcceptanceIsNotExitConfirmation() throws Exception {
        var delegate=delegate(ResultMode.POLL);
        when(delegate.cancel(12L,2,null,"job12")).thenReturn(Observation.accepted("job12"));
        assertEquals(Phase.ACCEPTED,wrap(delegate).cancel(12L,2,null,"job12").phase());
    }
    @Test void cancellationRequiresMatchingBusinessIdentity() throws Exception {
        var delegate=delegate(ResultMode.POLL);
        when(delegate.cancel(12L,2,null,"job12")).thenReturn(new Observation(Phase.CANCELLED,"other",null,null));
        assertThrows(SecurityException.class,()->wrap(delegate).cancel(12L,2,null,"job12"));
    }
    @Test void pauseAcceptanceAndCheckpointConfirmationRemainSeparate() throws Exception {
        var delegate=delegate(ResultMode.POLL);var command=command(Action.PAUSE);
        var checkpoint=new Checkpoint("checkpoint-12","v1","digest");
        when(delegate.requestPause(command)).thenReturn(observation(command,ControlPhase.ACCEPTED,null));
        when(delegate.observeControl(command)).thenReturn(observation(command,ControlPhase.PAUSED,checkpoint));
        var handler=wrap(delegate);
        assertEquals(ControlPhase.ACCEPTED,handler.requestPause(command).phase());
        assertEquals(checkpoint,handler.observeControl(command).checkpoint());
    }
    @Test void resumeDelegatesMatchingCheckpointAndNewEpochCommand() throws Exception {
        var delegate=delegate(ResultMode.POLL);var command=command(Action.RESUME);
        var checkpoint=new Checkpoint("checkpoint-12","v1","digest");
        when(delegate.resume(command,invocation,checkpoint)).thenReturn(observation(command,ControlPhase.RESUMED,checkpoint));
        assertEquals(ControlPhase.RESUMED,wrap(delegate).resume(command,invocation,checkpoint).phase());
    }
    @Test void resumeRejectsWrongAttemptAndSchemaBeforeBusinessCode() throws Exception {
        var delegate=delegate(ResultMode.POLL);var handler=wrap(delegate);var command=command(Action.RESUME);
        assertThrows(SecurityException.class,()->handler.resume(command,new Invocation(12L,3,invocation.context(),"token"),new Checkpoint("ref","v1","digest")));
        assertThrows(IllegalArgumentException.class,()->handler.resume(command,invocation,new Checkpoint("ref","v2","digest")));
        verify(delegate,never()).resume(any(),any(),any());
    }
    @Test void staleEpochControlResponseIsRejected() throws Exception {
        var delegate=delegate(ResultMode.POLL);var command=command(Action.TERMINATE);
        when(delegate.requestTermination(command)).thenReturn(new ControlObservation(command.commandId(),
                new ExecutionIdentity(12L,2,2,null),ControlPhase.TERMINATED,null,"receipt"));
        assertThrows(SecurityException.class,()->wrap(delegate).requestTermination(command));
    }
    @Test void resumeRejectsStaleEpochAndChangedInputBeforeBusinessCode() throws Exception {
        var delegate=delegate(ResultMode.POLL);var handler=wrap(delegate);var command=command(Action.RESUME);
        var checkpoint=new Checkpoint("ref","v1","digest");
        assertThrows(SecurityException.class,()->handler.resume(command,
                new Invocation(12L,2,invocation.context(),"token",2,"digest"),checkpoint));
        assertThrows(SecurityException.class,()->handler.resume(command,
                new Invocation(12L,2,invocation.context(),"token",3,"changed"),checkpoint));
        verify(delegate,never()).resume(any(),any(),any());
    }
    @Test void controlCannotCrossTenantOrConfuseActions() throws Exception {
        var delegate=delegate(ResultMode.POLL);var handler=wrap(delegate);
        assertThrows(IllegalArgumentException.class,()->handler.requestPause(command(Action.TERMINATE)));
        var original=command(Action.PAUSE);
        var foreign=new Command(original.commandId(),new ExecutionIdentity(12L,2,3,4L),Action.PAUSE,1,original.deadline(),"test");
        assertThrows(SecurityException.class,()->handler.requestPause(foreign));
        verify(delegate,never()).requestPause(any());
    }
    @Test void synchronousConvenienceHandlerDoesNotInventControlCapabilities() {
        var handler=new BeanJobHandler(Set.of("PLATFORM"),p->{},(i,p)->1);
        assertEquals(ResultMode.SYNC,handler.capabilities().resultMode());
        assertEquals(ControlCapabilities.unsupported(),handler.controlCapabilities());
        assertThrows(UnsupportedOperationException.class,()->handler.requestTermination(command(Action.TERMINATE)));
        assertThrows(UnsupportedOperationException.class,()->handler.query(12L,2,null,"job12"));
    }
    @Test void synchronousDelegateCannotReturnAcceptanceOnly() throws Exception {
        var delegate=delegate(ResultMode.SYNC);
        when(delegate.submit(invocation,Map.of())).thenReturn(Observation.accepted("job12"));
        assertThrows(IllegalStateException.class,()->wrap(delegate).submit(invocation,Map.of()));
    }
    @Test void synchronousResumeRequiresAndPreservesFinalBusinessResult() throws Exception {
        var delegate=delegate(ResultMode.SYNC);var command=command(Action.RESUME);var checkpoint=new Checkpoint("ref","v1","digest");
        when(delegate.resume(command,invocation,checkpoint)).thenReturn(observation(command,ControlPhase.RESUMED,null));
        assertThrows(IllegalStateException.class,()->wrap(delegate).resume(command,invocation,checkpoint));
        when(delegate.resume(command,invocation,checkpoint)).thenReturn(new ControlObservation(command.commandId(),command.execution(),
                ControlPhase.RESUMED,null,"receipt",Observation.success(12)));
        assertEquals(12,wrap(delegate).resume(command,invocation,checkpoint).result().result());
    }
    @Test void beanRejectsIsolatedKillCapability() {
        var delegate=delegate(ResultMode.POLL);
        when(delegate.controlCapabilities()).thenReturn(new ControlCapabilities(1,PauseMode.NONE,false,null,
                TerminationMode.ISOLATED_KILL,ConfirmationMode.QUERY));
        assertThrows(IllegalArgumentException.class,()->wrap(delegate));
    }
    @Test void advertisedScopesMustNotWidenBusinessAuthorization() {
        var handler=new BeanJobHandler(Set.of("*"),p->{},delegate(ResultMode.POLL));
        assertEquals(Set.of("PLATFORM"),handler.allowedScopes());
        assertThrows(SecurityException.class,()->handler.query(12L,2,4L,"job12"));
    }
}
