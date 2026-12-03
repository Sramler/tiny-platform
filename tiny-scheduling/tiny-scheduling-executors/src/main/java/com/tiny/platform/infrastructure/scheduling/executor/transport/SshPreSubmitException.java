package com.tiny.platform.infrastructure.scheduling.executor.transport;

import java.io.IOException;

/** SSH 命令尚未提交前的确定性连接/认证失败，可以安全地记为执行失败。 */
public final class SshPreSubmitException extends IOException {
    public SshPreSubmitException(String message, Throwable cause) { super(message, cause); }
}
