package com.tiny.platform.infrastructure.scheduling.service;

/**
 * 同步处理器在检查点落盘并退出业务后抛出此信号；不表示成功或失败。
 * 平台仍须校验持久化暂停命令与独立停止确认，不能仅凭异常释放业务互斥。
 */
public final class JobPausedException extends Exception {
    public JobPausedException() { super("执行段已协作退出，等待暂停确认"); }
}
