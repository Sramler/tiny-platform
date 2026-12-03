package com.tiny.web;

import com.tiny.web.core.GlobalResponse;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.zalando.problem.Problem;

/** Converts RFC-7807 responses to the legacy tiny-platform HTTP envelope. */
@ControllerAdvice
public class ProblemFormatAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,
            MethodParameter returnType,
            MediaType selectedContentType,
            Class<? extends HttpMessageConverter<?>> selectedConverterType,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        if (!(body instanceof Problem problem)) {
            return body;
        }
        int status = problem.getStatus() != null ? problem.getStatus().getStatusCode() : 500;
        Object codeValue = problem.getParameters().get("code");
        int code = codeValue instanceof Number number ? number.intValue() : status;
        Object messageValue = problem.getParameters().get("message");
        String message = messageValue instanceof String text
                ? text
                : problem.getDetail() != null ? problem.getDetail() : problem.getTitle();
        return GlobalResponse.error(code, message, status);
    }
}
