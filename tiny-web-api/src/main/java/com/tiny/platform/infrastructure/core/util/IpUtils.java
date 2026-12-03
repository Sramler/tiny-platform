package com.tiny.platform.infrastructure.core.util;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Servlet 请求客户端地址工具类
 */
public class IpUtils {

    /**
     * 仅消费容器解析后的客户端地址。转发头由可信代理 + Tomcat RemoteIpValve 处理，
     * 不在业务代码中再次信任客户端可伪造的 X-Forwarded-For / X-Real-IP。
     */
    public static String getClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }

        String ip = request.getRemoteAddr();
        if (ip != null && !ip.isEmpty()) {
            return ip.trim();
        }

        return "unknown";
    }
}
