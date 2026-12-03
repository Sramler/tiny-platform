package com.tiny.platform.scheduling.starter;

import com.tiny.platform.infrastructure.scheduling.executor.transport.JobTracingHeaders;
import com.tiny.platform.infrastructure.scheduling.executor.transport.RemoteJobHandler;
import com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange;
import com.tiny.platform.infrastructure.scheduling.executor.transport.SshPreSubmitException;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;

/** 仅组装受控部署目标，不包含任何业务脚本、数据库或任务链定义。 */
public class SshJobHandlerFactory {
    private final SshJobProperties properties;
    private final Supplier<Map<String, String>> tracing;

    public SshJobHandlerFactory(SshJobProperties properties, ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator) {
        this.properties = properties;
        Tracer activeTracer = tracer.getIfAvailable();
        Propagator activePropagator = propagator.getIfAvailable();
        this.tracing = activeTracer == null || activePropagator == null
                ? Map::of : new JobTracingHeaders(activeTracer, activePropagator);
    }

    public Map<String, JobHandler> handlers() {
        if (!properties.isEnabled()) return Map.of();
        Map<String, JobHandler> handlers = new HashMap<>();
        properties.getTargets().forEach((id, target) -> {
            if (!id.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}") || target == null)
                throw new IllegalArgumentException("SSH 执行目标 ID 无效");
            if (target.getCommand() == null || !target.getCommand().matches("tiny-job-[a-zA-Z0-9_-]+"))
                throw new IllegalArgumentException("SSH 远端命令必须是预部署的 tiny-job 白名单命令");
            Set<String> scopes = Set.copyOf(target.getScopes());
            if (scopes.isEmpty() || scopes.contains("*") || scopes.stream().anyMatch(scope ->
                    !"PLATFORM".equals(scope) && !scope.matches("TENANT:[1-9][0-9]*")))
                throw new IllegalArgumentException("SSH 执行目标必须显式限定运行域");
            Set<String> allowed = Set.copyOf(target.getAllowedParameters());
            if (allowed.stream().anyMatch(key -> !key.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}") || "batchDate".equals(key)))
                throw new IllegalArgumentException("SSH 业务参数白名单无效");
            JobHandler.ResultMode mode = JobHandler.ResultMode.valueOf(target.getResultMode());
            var handler = new RemoteJobHandler(
                    new JobHandler.Capabilities(JobHandler.Mode.SHELL, mode,
                            target.isQueryable(), target.isCancellable()), scopes,
                    request -> connection(target).exchange(request),
                    params -> validateParameters(params, allowed), tracing);
            handlers.put("shell:" + id, handler);
        });
        return Map.copyOf(handlers);
    }

    private static void validateParameters(Map<String, Object> params, Set<String> allowed) {
        if (params == null) throw new IllegalArgumentException("SSH 任务参数不可为空");
        if (params.keySet().stream().anyMatch(key ->
                !"batchDate".equals(key) && !allowed.contains(key)))
            throw new IllegalArgumentException("SSH 任务包含未授权参数");
        if (params.containsKey("batchDate")) {
            Object date = params.get("batchDate");
            if (!(date instanceof String text)) throw new IllegalArgumentException("batchDate 格式无效");
            LocalDate.parse(text);
        }
        if (params.toString().length() > 65536) throw new IllegalArgumentException("SSH 任务参数过大");
    }

    /** 每次执行时读取连接资料；介质不可用不影响 Worker 能力注册。 */
    private static SshJobExchange connection(SshJobProperties.Target target) throws IOException {
        Properties saved = new Properties();
        if (target.getConnectionFile() != null && !target.getConnectionFile().isBlank()) {
            Path path = Path.of(target.getConnectionFile());
            if (!path.isAbsolute()) throw new IllegalArgumentException("SSH 连接资料必须使用绝对路径");
            try (var input = Files.newInputStream(path)) { saved.load(input); }
            catch (IOException e) { throw new SshPreSubmitException("SSH 连接资料不可用", e); }
        }
        try {
            String auth = saved.getProperty("authentication", target.getAuthentication());
            SshJobExchange.Authentication authentication = SshJobExchange.Authentication.valueOf(auth);
            String host = saved.getProperty("host", target.getHost());
            String port = saved.getProperty("port", Integer.toString(target.getPort()));
            String user = saved.getProperty("username", target.getUsername());
            String fingerprint = saved.getProperty("fingerprint", target.getFingerprint());
            String key = saved.getProperty("privateKey", target.getKeyPath());
            Supplier<String> password = authentication == SshJobExchange.Authentication.PASSWORD
                    ? () -> {
                        String variable = target.getPasswordEnv();
                        if (variable == null || !variable.matches("[A-Z][A-Z0-9_]{0,63}"))
                            throw new IllegalArgumentException("SSH 密码环境变量未配置");
                        return System.getenv(variable);
                    } : null;
            return new SshJobExchange(host, Integer.parseInt(port), user, fingerprint, target.getCommand(),
                    authentication, key == null || key.isBlank() ? null : Path.of(key), password);
        } catch (RuntimeException invalidDeployment) {
            throw new SshPreSubmitException("SSH 部署连接配置无效", invalidDeployment);
        }
    }
}
