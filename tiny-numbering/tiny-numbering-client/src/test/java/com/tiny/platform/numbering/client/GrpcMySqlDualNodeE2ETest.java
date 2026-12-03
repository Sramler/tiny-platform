package com.tiny.platform.numbering.client;

import com.tiny.platform.numbering.grpc.v1.GenerateAndBindRequest;
import com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Opt-in real gate. Both targets must be independently running numbering nodes
 * backed by the same MySQL schema and validating the supplied OAuth2 JWTs.
 */
@EnabledIfEnvironmentVariable(named = "NUMBERING_E2E_ENABLED", matches = "true")
class GrpcMySqlDualNodeE2ETest {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of(
            "authorization", Metadata.ASCII_STRING_MARSHALLER);

    @Test
    void authenticatedDualNodeClusterIsUniqueIdempotentAndTenantIsolated() throws Exception {
        String targetA = required("NUMBERING_E2E_GRPC_TARGET_A");
        String targetB = required("NUMBERING_E2E_GRPC_TARGET_B");
        String tokenA = required("NUMBERING_E2E_TOKEN_A");
        String tokenB = required("NUMBERING_E2E_TOKEN_B");
        String ruleCode = required("NUMBERING_E2E_RULE_CODE");
        int operations = Integer.parseInt(System.getenv().getOrDefault("NUMBERING_E2E_OPERATIONS", "100"));
        long maxP95Millis = Long.parseLong(System.getenv().getOrDefault("NUMBERING_E2E_MAX_P95_MS", "2000"));
        double minThroughput = Double.parseDouble(System.getenv().getOrDefault("NUMBERING_E2E_MIN_OPS_PER_SECOND", "1"));

        ManagedChannel channelA = channel(targetA);
        ManagedChannel channelB = channel(targetB);
        try {
            var anonymous = NumberingServiceGrpc.newBlockingStub(channelA);
            assertThatThrownBy(() -> anonymous.generateAndBind(request(ruleCode, "anonymous", "anonymous")))
                    .isInstanceOfSatisfying(StatusRuntimeException.class,
                            error -> assertThat(error.getStatus().getCode())
                                    .isEqualTo(Status.Code.UNAUTHENTICATED));

            var tenantAOnA = authenticated(channelA, tokenA);
            var tenantAOnB = authenticated(channelB, tokenA);
            String replayId = "e2e-replay-" + UUID.randomUUID();
            var first = tenantAOnA.generateAndBind(request(ruleCode, replayId, replayId));
            var replay = tenantAOnB.generateAndBind(request(ruleCode, replayId, replayId));
            assertThat(replay.getAllocationId()).isEqualTo(first.getAllocationId());
            assertThat(replay.getValue()).isEqualTo(first.getValue());

            var executor = Executors.newFixedThreadPool(Math.min(operations, 16));
            try {
                List<Callable<String>> calls = new ArrayList<>();
                List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
                String runId = UUID.randomUUID().toString();
                long runStarted = System.nanoTime();
                for (int index = 0; index < operations; index++) {
                    int current = index;
                    calls.add(() -> {
                        String id = "e2e-" + runId + '-' + current;
                        var stub = current % 2 == 0 ? tenantAOnA : tenantAOnB;
                        long started = System.nanoTime();
                        try { return stub.withDeadlineAfter(30, TimeUnit.SECONDS)
                                .generateAndBind(request(ruleCode, id, id)).getValue(); }
                        finally { latencies.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)); }
                    });
                }
                var results = executor.invokeAll(calls);
                var values = new HashSet<String>();
                for (var result : results) values.add(result.get(30, TimeUnit.SECONDS));
                assertThat(values).hasSize(operations);
                long elapsedNanos=System.nanoTime()-runStarted;
                Collections.sort(latencies);
                long p95=latencies.get(Math.max(0,(int)Math.ceil(latencies.size()*0.95)-1));
                double throughput=operations/(elapsedNanos/1_000_000_000.0);
                assertThat(p95).as("p95 latency milliseconds").isLessThanOrEqualTo(maxP95Millis);
                assertThat(throughput).as("operations per second").isGreaterThanOrEqualTo(minThroughput);
            } finally {
                executor.shutdownNow();
            }

            String isolationId = "e2e-isolation-" + UUID.randomUUID();
            var tenantA = tenantAOnA.generateAndBind(request(ruleCode, isolationId, isolationId));
            var tenantB = authenticated(channelB, tokenB)
                    .generateAndBind(request(ruleCode, isolationId, isolationId));
            assertThat(tenantB.getAllocationId()).isNotEqualTo(tenantA.getAllocationId());
        } finally {
            channelA.shutdownNow().awaitTermination(10, TimeUnit.SECONDS);
            channelB.shutdownNow().awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private static NumberingServiceGrpc.NumberingServiceBlockingStub authenticated(
            ManagedChannel channel, String token) {
        Metadata metadata = new Metadata();
        metadata.put(AUTHORIZATION, "Bearer " + token);
        return NumberingServiceGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }

    private static ManagedChannel channel(String target) {
        // TLS is the default. Plaintext must be explicitly enabled for isolated CI networks.
        ManagedChannelBuilder<?> builder = ManagedChannelBuilder.forTarget(target);
        if (Boolean.parseBoolean(System.getenv().getOrDefault("NUMBERING_E2E_PLAINTEXT", "false"))) {
            builder.usePlaintext();
        }
        return builder.build();
    }

    private static GenerateAndBindRequest request(String ruleCode, String requestId, String businessId) {
        return GenerateAndBindRequest.newBuilder().setRuleCode(ruleCode).setRequestId(requestId)
                .setBusinessType("NUMBERING_E2E").setBusinessId(businessId).build();
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required");
        return value;
    }
}
