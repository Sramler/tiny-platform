package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobControlHandler;
import java.util.Map;
import java.util.Objects;

/**
 * HTTP、gRPC、SSH 共用控制协议。与结果协议区分：控制受理不等于业务完成。
 * command 中的身份、epoch、版本、截止时间必须来自平台持久化协调器。
 */
@FunctionalInterface
public interface JobControlExchange {
    record Request(String operation, JobControlHandler.Command command,
                   RemoteJobHandler.Request resume, JobControlHandler.Checkpoint checkpoint,
                   Map<String,String> tracing) {
        public Request {
            if(!java.util.Set.of("pause","resume","terminate","observeControl").contains(operation))
                throw new IllegalArgumentException("无效控制操作");
            Objects.requireNonNull(command);
            if("resume".equals(operation) && (resume==null || checkpoint==null))
                throw new IllegalArgumentException("恢复缺少执行上下文或检查点");
            if(!"resume".equals(operation) && (resume!=null || checkpoint!=null))
                throw new IllegalArgumentException("非恢复请求不能携带恢复上下文");
            tracing=Map.copyOf(tracing);
        }
        @Override public String toString() { return "ControlRequest[operation="+operation+", commandId="+command.commandId()+"]"; }
    }
    JobControlHandler.ControlObservation exchangeControl(Request request) throws Exception;
}
