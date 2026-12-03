package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class RemoteJobHandlerTest {
    private JobHandler.Invocation invocation(Long tenant) {
        return new JobHandler.Invocation(12L,2,SchedulingExecutionContext.builder().executionTenantId(tenant).chainRunId(42L).build(),"not-logged");
    }
    private RemoteJobHandler handler(JobHandler.ResultMode mode,RemoteJobHandler.Exchange exchange) {
        return new RemoteJobHandler(new JobHandler.Capabilities(JobHandler.Mode.HTTP,mode,mode==JobHandler.ResultMode.POLL,false),
                Set.of("PLATFORM"),exchange,parameters->{});
    }
    @Test void metadataMustNotPolluteBusinessParameters() throws Exception {
        var seen=new AtomicReference<RemoteJobHandler.Request>();
        var handler=handler(JobHandler.ResultMode.CALLBACK,request->{seen.set(request);return JobHandler.Observation.accepted("remote-12");});
        handler.submit(invocation(null),Map.of("batchDate","2026-09-21"));
        assertEquals(Map.of("batchDate","2026-09-21"),seen.get().parameters());
        assertEquals(42L,seen.get().context().get("chainRunId"));
        assertEquals("job:12:2",seen.get().idempotencyKey());
        assertFalse(seen.get().toString().contains("not-logged"));
    }
    @Test void crossTenantMustFailBeforeTransport() {
        var handler=handler(JobHandler.ResultMode.SYNC,request->{fail("不允许跨域派发");return null;});
        assertThrows(SecurityException.class,()->handler.submit(invocation(3L),Map.of()));
    }
    @Test void synchronousAcceptanceIsNotBusinessSuccess() {
        var handler=handler(JobHandler.ResultMode.SYNC,request->JobHandler.Observation.accepted("remote"));
        assertThrows(IllegalStateException.class,()->handler.submit(invocation(null),Map.of()));
    }
    @Test void queryMustRejectAnotherRemoteExecution() {
        var handler=handler(JobHandler.ResultMode.POLL,request->new JobHandler.Observation(JobHandler.Phase.SUCCESS,"other",null,null));
        assertThrows(SecurityException.class,()->handler.query(12L,2,null,"expected"));
    }
    @Test void unsupportedCancellationMustNotDispatch() {
        var handler=handler(JobHandler.ResultMode.POLL,request->{fail("不能假装支持取消");return null;});
        assertThrows(UnsupportedOperationException.class,()->handler.cancel(12L,2,null,"remote"));
    }
    @Test void beanUsesSameContextAndReportsActualResult() throws Exception {
        var handler=new BeanJobHandler(Set.of("PLATFORM"),params->{},(invocation,params)->params.get("value"));
        assertEquals(7,handler.submit(invocation(null),Map.of("value",7)).result());
        assertThrows(SecurityException.class,()->handler.submit(invocation(3L),Map.of()));
    }
    @Test void remoteTargetsAndAuthenticationCannotSilentlyDowngrade() {
        assertThrows(IllegalArgumentException.class,()->new HttpJobExchange(java.net.URI.create("http://example.com/job"),
                java.time.Duration.ofSeconds(2),Map::of,true));
        assertThrows(IllegalArgumentException.class,()->new SshJobExchange("localhost",22,"worker","SHA256:"+"a".repeat(43),
                "script; id",SshJobExchange.Authentication.PASSWORD,null,()->"secret"));
    }
}
