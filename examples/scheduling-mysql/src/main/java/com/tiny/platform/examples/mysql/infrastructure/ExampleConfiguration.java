package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobResultCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Explicit acceptance-only composition. Migrations and fixtures are never run at application startup. */
@AutoConfiguration
@Profile("scheduling-mysql-acceptance & !production & (!prod | standard-extend)")
@ConditionalOnProperty(name = "tiny.scheduling.mysql-example.enabled", havingValue = "true")
public class ExampleConfiguration {
    /** 独立开关；不因启用普通卸数示例就默认开放检查点控制服务。 */
    @Bean(destroyMethod="close")
    @ConditionalOnProperty(name="tiny.scheduling.mysql-example.checkpoint-remote-enabled",havingValue="true")
    CheckpointRemoteEndpoint mysqlCheckpointRemoteEndpoint(Environment environment) throws Exception {
        var source=ExampleDatabase.connect(environment.getRequiredProperty("tiny.scheduling.mysql-example.jdbc-url"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.username"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.password"));
        return new CheckpointRemoteEndpoint(new CheckpointExportStore(source),
                environment.getProperty("tiny.scheduling.mysql-example.checkpoint-delay-ms",Long.class,1000L),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-secret"));
    }
    @Bean
    @ConditionalOnProperty(name="tiny.scheduling.mysql-example.checkpoint-remote-enabled",havingValue="true")
    JobHandler mysqlCheckpointHttp(CheckpointRemoteEndpoint endpoint){return endpoint.handler(JobHandler.Mode.HTTP);}
    @Bean
    @ConditionalOnProperty(name="tiny.scheduling.mysql-example.checkpoint-remote-enabled",havingValue="true")
    JobHandler mysqlCheckpointGrpc(CheckpointRemoteEndpoint endpoint){return endpoint.handler(JobHandler.Mode.GRPC);}
    /** 仅显式启用时注册；SSH 目标、主机指纹和认证方式全部由受控部署配置指定。 */
    @Bean
    @ConditionalOnProperty(name="tiny.scheduling.mysql-example.checkpoint-ssh-enabled",havingValue="true")
    com.tiny.platform.infrastructure.scheduling.service.JobControlHandler mysqlCheckpointShell(Environment environment) {
        var mode=com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.valueOf(
                environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-authentication"));
        var key=mode==com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.PRIVATE_KEY
                ?java.nio.file.Path.of(environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-private-key")):null;
        java.util.function.Supplier<String> password=mode==com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.PASSWORD
                ?()->environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-password"):null;
        return CheckpointSshHandler.create(environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-host"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-port",Integer.class),
                environment.getProperty("tiny.scheduling.mysql-example.checkpoint-ssh-username","exporter"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.checkpoint-ssh-fingerprint"),mode,key,password);
    }
    @Bean
    @ConditionalOnProperty(name="tiny.scheduling.mysql-example.checkpoint-enabled",havingValue="true")
    JobHandler mysqlCheckpointBean(Environment environment) {
        var source=ExampleDatabase.connect(environment.getRequiredProperty("tiny.scheduling.mysql-example.jdbc-url"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.username"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.password"));
        var business=new CheckpointBeanHandler(new CheckpointExportStore(source),
                environment.getProperty("tiny.scheduling.mysql-example.checkpoint-delay-ms",Long.class,1000L));
        return new com.tiny.platform.infrastructure.scheduling.executor.transport.BeanJobHandler(
                java.util.Set.of("PLATFORM"),parameters->{},business);
    }
    @Bean(destroyMethod = "close")
    ExampleTransports mysqlExampleTransports(Environment environment, ObjectProvider<JobResultCallback> receiver) throws Exception {
        var source = ExampleDatabase.connect(environment.getRequiredProperty("tiny.scheduling.mysql-example.jdbc-url"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.username"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.password"));
        // PLATFORM only at present; tenant handlers must use independently scoped credentials/registration.
        boolean callbacks = environment.getProperty("tiny.scheduling.mysql-example.callback-enabled", Boolean.class, false);
        return new ExampleTransports(new ExampleJobStore(source), null,
                environment.getRequiredProperty("tiny.scheduling.mysql-example.service-secret"),
                callbacks ? new CallbackCipher(environment.getRequiredProperty("tiny.scheduling.mysql-example.callback-key")) : null,
                callbacks ? (id, attempt, tenant, token, result) -> receiver.getObject().callback(id, attempt, tenant, token, result) : null);
    }
    @Bean JobHandler mysqlHttpPrepare(ExampleTransports runtime) {
        return runtime.handler(JobHandler.Mode.HTTP, ExampleJobStore.Operation.PREPARE, false);
    }
    @Bean JobHandler mysqlGrpcIncrement(ExampleTransports runtime) {
        return runtime.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.INCREMENT, false);
    }
    @Bean JobHandler mysqlGrpcFullPoll(ExampleTransports runtime) {
        return runtime.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, true);
    }
    @Bean
    @ConditionalOnProperty(name = "tiny.scheduling.mysql-example.callback-enabled", havingValue = "true")
    JobHandler mysqlGrpcFullCallback(ExampleTransports runtime) {
        return runtime.handler(JobHandler.Mode.GRPC, ExampleJobStore.Operation.FULL, JobHandler.ResultMode.CALLBACK);
    }
    @Bean
    @ConditionalOnProperty(name = "tiny.scheduling.mysql-example.callback-enabled", havingValue = "true")
    org.springframework.beans.factory.SmartInitializingSingleton mysqlCallbackReceiverRequired(ObjectProvider<JobResultCallback> receiver) {
        // Late check avoids a registry/callback-service construction cycle, but still fails startup if missing.
        return () -> receiver.getObject();
    }
    @Bean
    @ConditionalOnProperty(name = "tiny.scheduling.mysql-example.ssh-enabled", havingValue = "true")
    SshExportHandler mysqlFullExportSshPoll(Environment environment) {
        return new SshExportHandler(environment.getRequiredProperty("tiny.scheduling.mysql-example.ssh-host"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.ssh-port", Integer.class),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.ssh-fingerprint"),
                java.nio.file.Path.of(environment.getRequiredProperty("tiny.scheduling.mysql-example.ssh-private-key")), null);
    }
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = {"tiny.scheduling.mysql-example.delivery-enabled", "tiny.scheduling.mysql-example.ssh-enabled"}, havingValue = "true")
    ExampleReceiptHttp mysqlDeliveryReceiver(Environment environment, ObjectProvider<JobResultCallback> receiver) throws Exception {
        var source = ExampleDatabase.connect(environment.getRequiredProperty("tiny.scheduling.mysql-example.jdbc-url"),
                environment.getRequiredProperty("tiny.scheduling.mysql-example.username"), environment.getRequiredProperty("tiny.scheduling.mysql-example.password"));
        boolean callbacks = environment.getProperty("tiny.scheduling.mysql-example.callback-enabled", Boolean.class, false);
        return new ExampleReceiptHttp(new ExampleReceiptStore(source), null, environment.getRequiredProperty("tiny.scheduling.mysql-example.delivery-secret"),
                callbacks ? new CallbackCipher(environment.getRequiredProperty("tiny.scheduling.mysql-example.callback-key")) : null,
                callbacks ? (id, attempt, tenant, token, result) -> receiver.getObject().callback(id, attempt, tenant, token, result) : null);
    }
    @Bean
    @ConditionalOnProperty(name = {"tiny.scheduling.mysql-example.delivery-enabled", "tiny.scheduling.mysql-example.ssh-enabled"}, havingValue = "true")
    JobHandler mysqlHttpDeliveryPoll(ExampleReceiptHttp receiver, SshExportHandler source, Environment environment,
            org.springframework.jdbc.core.JdbcTemplate jdbc) {
        return new HttpDeliveryHandler(receiver.deliveryEndpoint(), environment.getRequiredProperty("tiny.scheduling.mysql-example.delivery-secret"), null, source)
                .withExportResolver(exportResolver(jdbc));
    }
    @Bean
    @ConditionalOnProperty(name = {"tiny.scheduling.mysql-example.delivery-enabled", "tiny.scheduling.mysql-example.ssh-enabled", "tiny.scheduling.mysql-example.callback-enabled"}, havingValue = "true")
    JobHandler mysqlHttpDeliveryCallback(ExampleReceiptHttp receiver, SshExportHandler source, Environment environment,
            org.springframework.jdbc.core.JdbcTemplate jdbc) {
        return new HttpDeliveryHandler(receiver.deliveryEndpoint(), environment.getRequiredProperty("tiny.scheduling.mysql-example.delivery-secret"), null, source, JobHandler.ResultMode.CALLBACK)
                .withExportResolver(exportResolver(jdbc));
    }

    private static HttpDeliveryHandler.ExportResolver exportResolver(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        // Example-only binding, not arbitrary expressions: same run/tenant, direct predecessor,
        // completed SSH handler and matching dataset. Never select the latest global export.
        return (invocation, code, dataset) -> {
            var rows = jdbc.query("""
                    SELECT e.id,e.attempt_no FROM scheduling_task_instance e
                    JOIN scheduling_task_instance current_node ON current_node.id=?
                      AND current_node.chain_run_id=e.chain_run_id
                      AND current_node.chain_version_id=e.chain_version_id
                      AND current_node.tenant_id <=> e.tenant_id
                    JOIN scheduling_chain_edge edge ON edge.chain_version_id=e.chain_version_id
                      AND edge.from_node_code=e.node_code AND edge.to_node_code=current_node.node_code
                      AND edge.tenant_id <=> e.tenant_id
                    JOIN scheduling_handler_execution h ON h.instance_id=e.id AND h.attempt_no=e.attempt_no
                      AND h.tenant_id <=> e.tenant_id
                    WHERE e.chain_run_id=? AND e.tenant_id <=> ? AND e.node_code=? AND e.status='SUCCESS'
                      AND h.handler_id='shell:mysqlFullExportSshPoll' AND h.phase='SUCCESS'
                      AND JSON_UNQUOTE(JSON_EXTRACT(h.result_json,'$.batchId'))=?
                    """, (rs, n) -> new long[]{rs.getLong(1), rs.getLong(2)}, invocation.instanceId(),
                    invocation.context().getChainRunId(), invocation.context().getExecutionTenantId(), code, dataset);
            return rows.size()==1 ? rows.getFirst() : null;
        };
    }
}
