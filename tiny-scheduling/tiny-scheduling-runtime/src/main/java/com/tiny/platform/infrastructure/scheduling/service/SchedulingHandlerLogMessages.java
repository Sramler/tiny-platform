package com.tiny.platform.infrastructure.scheduling.service;

/** 将 Handler ID 的配置语义与真实执行位置分开，避免把 local 开发目标误读为进程内执行。 */
final class SchedulingHandlerLogMessages {
    private SchedulingHandlerLogMessages() {}

    static String describe(String handlerId) {
        if (handlerId == null) return "Handler ID：未知";
        if (handlerId.startsWith("shell:")) {
            return "运行模式：SHELL；传输：SSH 远端介质；目标配置 ID：" + handlerId.substring("shell:".length());
        }
        if (handlerId.startsWith("http:")) {
            return "运行模式：HTTP；目标配置 ID：" + handlerId.substring("http:".length());
        }
        if (handlerId.startsWith("grpc:")) {
            return "运行模式：GRPC；目标配置 ID：" + handlerId.substring("grpc:".length());
        }
        return "Handler ID：" + handlerId;
    }
}
