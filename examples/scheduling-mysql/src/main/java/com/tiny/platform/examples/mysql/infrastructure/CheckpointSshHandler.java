package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.executor.transport.RemoteControlJobHandler;
import com.tiny.platform.infrastructure.scheduling.executor.transport.RemoteJobHandler;
import com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange;
import com.tiny.platform.infrastructure.scheduling.service.JobControlHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** 验收专用 SSH 检查点业务；传输、认证和控制协议由调度模块实现，远端只运行白名单 Perl 命令。 */
public final class CheckpointSshHandler {
    private CheckpointSshHandler() {}

    public static JobControlHandler create(String host, int port, String username, String fingerprint,
            SshJobExchange.Authentication authentication, Path key, Supplier<String> password) {
        var exchange=new SshJobExchange(host,port,username,fingerprint,"tiny-checkpoint-v1",authentication,key,password);
        var execution=new RemoteJobHandler(new JobHandler.Capabilities(JobHandler.Mode.SHELL,
                JobHandler.ResultMode.POLL,true,false),Set.of("PLATFORM"),exchange,CheckpointSshHandler::validate);
        var controls=new JobControlHandler.ControlCapabilities(1,JobControlHandler.PauseMode.CHECKPOINT_EXIT,
                true,"mysql-export-v1",JobControlHandler.TerminationMode.NONE,
                JobControlHandler.ConfirmationMode.QUERY,true);
        return new RemoteControlJobHandler(execution,exchange,controls,Map::of);
    }

    private static void validate(Map<String,Object> parameters) {
        ExampleParameters.require(parameters,Set.of("datasetKey"));
        if(!(parameters.get("datasetKey") instanceof String dataset)) throw new IllegalArgumentException("缺少数据集");
        new DatasetIdentity(null,dataset);
    }
}
