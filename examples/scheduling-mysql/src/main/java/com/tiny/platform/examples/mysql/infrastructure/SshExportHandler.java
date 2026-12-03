package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange;
import java.nio.file.Path;
import java.util.*;

/** MySQL 卸载业务扩展：只负责参数、制品及远端身份校验；SSH 认证和通道由调度通用模块实现。 */
public final class SshExportHandler implements JobHandler {
    private final SshJobExchange transport;
    private final Long tenant;
    public SshExportHandler(String host, int port, String fingerprint, Path privateKey, Long tenant) {
        if (host == null || !host.matches("[a-zA-Z0-9.-]+") || port < 1 || port > 65535
                || fingerprint == null || !fingerprint.matches("SHA256:[a-zA-Z0-9+/]{43}") || !privateKey.isAbsolute())
            throw new IllegalArgumentException("Explicit SSH host, pinned SHA256 key and private key required");
        if (tenant != null && tenant <= 0) throw new IllegalArgumentException("Invalid scope");
        this.transport=new SshJobExchange(host,port,"exporter",fingerprint,"tiny-export-v1",
                SshJobExchange.Authentication.PRIVATE_KEY,privateKey,null);
        this.tenant=tenant;
    }
    public Capabilities capabilities() { return new Capabilities(Mode.SHELL, ResultMode.POLL, true, false); }
    public Set<String> allowedScopes() { return Set.of(tenant == null ? "PLATFORM" : "TENANT:" + tenant); }
    private void check(Long actual) { if (!Objects.equals(tenant, actual)) throw new SecurityException("SSH scope denied"); }
    private static String id(long instance, int attempt) {
        ExampleJobStore.key(instance, attempt);
        return "ssh_job_" + instance + "_" + attempt;
    }
    public void validate(Invocation invocation, Map<String,Object> parameters) {
        check(invocation.context().getExecutionTenantId());
        ExampleParameters.require(parameters, Set.of("dataset"));
        if (!(parameters.get("dataset") instanceof String dataset))
            throw new IllegalArgumentException("Only dataset is accepted");
        new DatasetIdentity(tenant, dataset);
    }
    public Observation submit(Invocation invocation, Map<String,Object> parameters) throws Exception {
        validate(invocation, parameters);
        String dataset = (String) parameters.get("dataset");
        invocation.log("SSH MySQL FULL export submit; instance=" + invocation.instanceId());
        return exchange(Map.of("action","submit","instance",invocation.instanceId(),"attempt",invocation.attempt(),"dataset",dataset,"kind","FULL"),
                id(invocation.instanceId(), invocation.attempt()));
    }
    public Observation query(Long instance, int attempt, Long tenantId, String remoteId) throws Exception {
        check(tenantId);
        if (!id(instance,attempt).equals(remoteId)) throw new SecurityException("SSH remote identity mismatch");
        return exchange(Map.of("action","query","instance",instance,"attempt",attempt), remoteId);
    }
    /** 只能读取该作业账本登记的制品，调用方不能指定任意远端路径。 */
    public ExampleReceiptHttp.Upload artifact(long instance, int attempt, Long tenantId, String dataset) throws Exception {
        check(tenantId);
        var identity = new DatasetIdentity(tenantId, dataset);
        var observation = exchange(Map.of("action", "artifact", "instance", instance, "attempt", attempt), id(instance, attempt));
        if (observation.phase() != Phase.SUCCESS || !(observation.result() instanceof Map<?,?> result))
            throw new java.io.IOException("SSH artifact unavailable");
        byte[] content = Base64.getDecoder().decode((String) result.get("content"));
        byte[] manifest = Base64.getDecoder().decode((String) result.get("manifest"));
        new ExportArtifactValidator().validate(identity, "FULL", content, manifest);
        return new ExampleReceiptHttp.Upload(dataset, "FULL", content, manifest);
    }
    private Observation exchange(Map<String,Object> request, String expectedId) throws Exception {
        var observation=transport.exchangePayload(request,"artifact".equals(request.get("action")) ? 12*1024*1024 : 65536);
        if (!expectedId.equals(observation.remoteId())) throw new SecurityException("Unexpected remote result identity");
        return observation;
    }
}
