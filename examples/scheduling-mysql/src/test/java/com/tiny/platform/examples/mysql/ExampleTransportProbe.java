package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.util.Map;
import javax.sql.DataSource;

/** Isolated real-link component probe: real HTTP, gRPC and MySQL; not platform scheduler E2E. */
public final class ExampleTransportProbe {
    public static void main(String[] args) throws Exception {
        DataSource source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        ExampleStore business = new ExampleStore(source);
        DatasetIdentity scope = new DatasetIdentity(null, "e2e_unload_99887766");
        DatasetIdentity failureScope = new DatasetIdentity(null, "e2e_unload_66554433");
        String secret = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID();
        business.seed(scope);
        try {
            business.seed(failureScope);
            String remote;
            try (var transport = new ExampleTransports(new ExampleJobStore(source), null, secret)) {
                var http = transport.handler(JobHandler.Mode.HTTP, ExampleJobStore.Operation.PREPARE, false);
                var grpc = transport.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.INCREMENT, false);
                var full = transport.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, true);
                var params = Map.<String,Object>of("dataset", scope.key());
                require(http.submit(invocation(1, null), params).phase() == JobHandler.Phase.SUCCESS, "HTTP preparation");
                require(grpc.submit(invocation(2, null), params).phase() == JobHandler.Phase.SUCCESS, "gRPC increment");
                var accepted = full.submit(invocation(3, null), params);
                require(accepted.phase() == JobHandler.Phase.ACCEPTED, "Durable async acceptance");
                remote = accepted.remoteId();
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
                JobHandler.Observation result;
                do {
                    result = full.query(3L, 1, null, remote);
                    if (result.phase().terminal()) break;
                    Thread.sleep(25);
                } while (System.nanoTime() < deadline);
                require(result.phase() == JobHandler.Phase.SUCCESS, "gRPC async terminal result");
                require(((Number)((Map<?,?>)result.result()).get("rows")).longValue() == 100, "Full rows");
                require(full.submit(invocation(3, null), params).phase() == JobHandler.Phase.SUCCESS, "Duplicate delivery");
                require(business.count("example_remote_job", scope) == 3, "One durable job per attempt");
                try { http.submit(invocation(4, 11L), params); throw new AssertionError("Wrong tenant accepted"); }
                catch (SecurityException expected) { }
                try { full.query(4L, 1, null, remote); throw new AssertionError("Wrong remote identity accepted"); }
                catch (SecurityException expected) { }
                for (var mode : java.util.List.of(JobHandler.Mode.HTTP, JobHandler.Mode.GRPC)) {
                    try {
                        transport.call(mode, new ExampleTransports.Request("query", 1, 1, null, null, false), "invalid");
                        throw new AssertionError("Wrong service credential accepted");
                    } catch (SecurityException expected) { }
                    catch (io.grpc.StatusRuntimeException expected) {
                        require(expected.getStatus().getCode() == io.grpc.Status.Code.PERMISSION_DENIED, "gRPC denial code");
                    }
                }
                try {
                    transport.call(JobHandler.Mode.GRPC, new ExampleTransports.Request("submit", 1, 1, scope.key(), ExampleJobStore.Operation.FULL, false), secret);
                    throw new AssertionError("Changed request accepted");
                } catch (io.grpc.StatusRuntimeException expected) {
                    require(expected.getStatus().getCode() == io.grpc.Status.Code.INVALID_ARGUMENT, "Request conflict rejected");
                }
                require(!full.capabilities().cancellable(), "Unimplemented cancellation must not be advertised");
                var failureParams = Map.<String,Object>of("dataset", failureScope.key());
                http.submit(invocation(7, null), failureParams);
                var fullSync = transport.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, false);
                require(fullSync.submit(invocation(8, null), failureParams).phase() == JobHandler.Phase.FAILED,
                        "Unready increment must fail full build");
                require(business.count("example_full", failureScope) == 0, "Failed transaction left side effects");
                grpc.submit(invocation(9, null), failureParams);
                var retry = new JobHandler.Invocation(8L, 2, SchedulingExecutionContext.builder().build(), null);
                require(fullSync.submit(retry, failureParams).phase() == JobHandler.Phase.SUCCESS, "New attempt after corrected precondition");
                require(fullSync.query(8L, 1, null, ExampleJobStore.key(8, 1)).phase() == JobHandler.Phase.FAILED,
                        "Retry overwrote failed attempt history");
            }
            try (var restarted = new ExampleTransports(new ExampleJobStore(source), null, secret)) {
                var recovered = restarted.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, true)
                        .query(3L, 1, null, remote);
                require(recovered.phase() == JobHandler.Phase.SUCCESS, "Result survives service restart");
                // Submission persisted before process/queue admission; polling must recover only ACCEPTED work.
                new ExampleJobStore(source).accept(scope, ExampleJobStore.key(5, 1), ExampleJobStore.Operation.FULL);
                var recoveredHandler = restarted.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, true);
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
                JobHandler.Observation state;
                do {
                    state = recoveredHandler.query(5L, 1, null, ExampleJobStore.key(5, 1));
                    if (state.phase().terminal()) break;
                    Thread.sleep(25);
                } while (System.nanoTime() < deadline);
                require(state.phase() == JobHandler.Phase.SUCCESS, "Accepted work recovery");
            }
            try (var otherTenant = new ExampleTransports(new ExampleJobStore(source), 11L, secret)) {
                try {
                    otherTenant.call(JobHandler.Mode.HTTP, new ExampleTransports.Request("query", 3, 1, null, null, false), secret);
                    throw new AssertionError("Service principal leaked platform job to tenant");
                } catch (SecurityException expected) { }
            }
            System.out.println("PASS HTTP SYNC, gRPC SYNC/POLL, durable restart query, duplicate/conflict, credential/scope/identity denial");
        } finally {
            business.cleanup(scope);
            if (business.count("example_dataset", failureScope) != 0) business.cleanup(failureScope);
        }
        require(business.count("example_remote_job", scope) == 0, "Remote job cleanup");
    }
    private static JobHandler.Invocation invocation(long id, Long tenant) {
        return new JobHandler.Invocation(id, 1, SchedulingExecutionContext.builder().executionTenantId(tenant).build(), null);
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
