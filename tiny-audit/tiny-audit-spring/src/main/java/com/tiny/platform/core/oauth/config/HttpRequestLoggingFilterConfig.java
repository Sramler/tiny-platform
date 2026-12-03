package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.filter.HttpRequestLoggingFilter;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import jakarta.servlet.Filter;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/**
 * HttpRequestLoggingFilter 配置
 * 使用 FilterRegistrationBean 手动注册过滤器，确保它在 Spring Security 之前执行
 * 位于 Boot 的 ServerHttpObservationFilter 之后、Spring Security 之前。
 */
@Configuration
@Profile("!e2e")
public class HttpRequestLoggingFilterConfig {

    /**
     * 创建 HttpRequestLoggingFilter Bean
     */
    @Bean
    public HttpRequestLoggingFilter httpRequestLoggingFilter(
            HttpRequestLoggingProperties properties,
            HttpRequestLogService logService,
            Environment environment,
            @Value("${spring.application.name:oauth-server}") String serviceName,
            Tracer tracer) {
        return new HttpRequestLoggingFilter(properties, logService, environment, serviceName, tracer);
    }

    /**
     * 注册 HttpRequestLoggingFilter，确保它在 Spring Security 过滤器链之前执行
     * 
     * 优先级设置：
     * - Boot HTTP observation: HIGHEST_PRECEDENCE + 1
     * - 本过滤器: HIGHEST_PRECEDENCE + 2，仍位于 Spring Security 之前
     */
    @Bean
    public FilterRegistrationBean<Filter> httpRequestLoggingFilterRegistration(
            HttpRequestLoggingFilter httpRequestLoggingFilter) {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
        registration.setFilter(httpRequestLoggingFilter);
        registration.addUrlPatterns("/*");
        registration.setName("httpRequestLoggingFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        registration.setAsyncSupported(true);
        return registration;
    }
}
