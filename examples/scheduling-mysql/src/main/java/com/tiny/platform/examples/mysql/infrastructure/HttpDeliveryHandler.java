package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

/** Acceptance-only fixed loopback receiver, artifact source is a pinned SSH handler. */
public final class HttpDeliveryHandler implements JobHandler {
    private final URI endpoint;
    private final String secret;
    private final Long tenant;
    private final SshExportHandler source;
    private final ResultMode resultMode;
    @FunctionalInterface public interface ExportResolver {
        long[] resolve(Invocation invocation, String nodeCode, String dataset);
    }
    private ExportResolver exportResolver;
    public HttpDeliveryHandler withExportResolver(ExportResolver resolver) {
        this.exportResolver = Objects.requireNonNull(resolver);
        return this;
    }
    private final ObjectMapper json = new ObjectMapper();
    public HttpDeliveryHandler(URI endpoint, String secret, Long tenant, SshExportHandler source) {
        this(endpoint, secret, tenant, source, ResultMode.POLL);
    }
    public HttpDeliveryHandler(URI endpoint, String secret, Long tenant, SshExportHandler source, ResultMode resultMode) {
        if (resultMode != ResultMode.POLL && resultMode != ResultMode.CALLBACK) throw new IllegalArgumentException("Unsupported delivery result mode");
        if (!"http".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost())
                || !"/delivery".equals(endpoint.getPath()) || endpoint.getRawQuery() != null || endpoint.getUserInfo() != null
                || secret == null || secret.length() < 32 || (tenant != null && tenant <= 0)) throw new IllegalArgumentException("Trusted local delivery configuration required");
        this.endpoint = endpoint; this.secret = secret; this.tenant = tenant; this.source = Objects.requireNonNull(source);
        this.resultMode = resultMode;
    }
    public Capabilities capabilities() { return new Capabilities(Mode.HTTP, resultMode, true, false); }
    public Set<String> allowedScopes() { return Set.of(tenant == null ? "PLATFORM" : "TENANT:" + tenant); }
    private void scope(Long actual) { if (!Objects.equals(tenant, actual)) throw new SecurityException("Delivery scope denied"); }
    public void validate(Invocation invocation, Map<String,Object> parameters) {
        scope(invocation.context().getExecutionTenantId());
        boolean chain = parameters != null && parameters.containsKey("exportNodeCode");
        ExampleParameters.require(parameters, chain ? Set.of("dataset", "exportNodeCode") : Set.of("dataset", "exportInstanceId", "exportAttempt"));
        if (!(parameters.get("dataset") instanceof String dataset)) throw new IllegalArgumentException("Dataset and export execution identity required");
        new com.tiny.platform.examples.mysql.domain.DatasetIdentity(tenant, dataset);
        if (chain) {
            if (exportResolver == null || invocation.context().getChainRunId() == null
                    || !(parameters.get("exportNodeCode") instanceof String code)
                    || !code.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Valid chain export source required");
        } else {
            positive(parameters.get("exportInstanceId"));
            Math.toIntExact(positive(parameters.get("exportAttempt")));
        }
    }
    public Observation submit(Invocation invocation, Map<String,Object> parameters) throws Exception {
        validate(invocation, parameters);
        String dataset = (String) parameters.get("dataset");
        long[] sourceIdentity = parameters.containsKey("exportNodeCode")
                ? exportResolver.resolve(invocation, (String) parameters.get("exportNodeCode"), dataset)
                : new long[]{positive(parameters.get("exportInstanceId")), positive(parameters.get("exportAttempt"))};
        if (sourceIdentity == null) return new Observation(Phase.FAILED, null, null, "EXPORT_SOURCE_NOT_READY");
        long exportInstance = sourceIdentity[0];
        int exportAttempt = Math.toIntExact(sourceIdentity[1]);
        String token = resultMode == ResultMode.CALLBACK ? invocation.callbackToken() : null;
        if (resultMode == ResultMode.CALLBACK && (token == null || token.isBlank())) throw new IllegalArgumentException("Callback token required");
        var upload = source.artifact(exportInstance, exportAttempt, tenant, dataset);
        return call(new ExampleReceiptHttp.Delivery("submit", invocation.instanceId(), invocation.attempt(), upload, token));
    }
    public Observation query(Long instance, int attempt, Long actualTenant, String remoteId) throws Exception {
        scope(actualTenant);
        if (!ExampleReceiptStore.jobKey(instance, attempt).equals(remoteId)) throw new SecurityException("Delivery identity mismatch");
        return call(new ExampleReceiptHttp.Delivery("query", instance, attempt, null));
    }
    private static long positive(Object value) {
        if (value == null || !value.toString().matches("[1-9][0-9]*")) throw new IllegalArgumentException("Positive execution identity required");
        return Long.parseLong(value.toString());
    }
    private Observation call(ExampleReceiptHttp.Delivery request) throws Exception {
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            var response = client.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(35))
                    .header("X-Example-Credential", secret).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(request))).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 403) throw new SecurityException("Delivery denied");
            if (response.statusCode() != 200 && response.statusCode() != 202) throw new java.io.IOException("Delivery unconfirmed: " + response.statusCode());
            var result = json.readValue(response.body(), Observation.class);
            if (!ExampleReceiptStore.jobKey(request.instance(), request.attempt()).equals(result.remoteId())) throw new SecurityException("Delivery result identity mismatch");
            return result;
        }
    }
}
