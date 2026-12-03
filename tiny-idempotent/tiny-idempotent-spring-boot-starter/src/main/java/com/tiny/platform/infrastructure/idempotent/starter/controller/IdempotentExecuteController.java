package com.tiny.platform.infrastructure.idempotent.starter.controller;

import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentContext;
import com.tiny.platform.infrastructure.idempotent.core.engine.IdempotentEngine;
import com.tiny.platform.infrastructure.idempotent.core.exception.IdempotentException;
import com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey;
import com.tiny.platform.infrastructure.idempotent.core.strategy.IdempotentStrategy;
import com.tiny.platform.infrastructure.idempotent.starter.properties.IdempotentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/idempotent")
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = "tiny.idempotent.http-api", name = "enabled", havingValue = "true")
public class IdempotentExecuteController {
    private static final Logger log = LoggerFactory.getLogger(IdempotentExecuteController.class);
    private final IdempotentEngine engine;
    private final IdempotentProperties properties;

    public IdempotentExecuteController(IdempotentEngine engine, IdempotentProperties properties) {
        this.engine = engine; this.properties = properties;
    }

    @PostMapping("/execute")
    public ResponseEntity<?> execute(@RequestBody ExecuteRequest request) {
        if (request.key == null || request.key.isBlank())
            return error(HttpStatus.BAD_REQUEST, "IDEMPOTENT_MISSING_PARAMETER", "key must not be blank");
        try {
            IdempotentKey key = IdempotentKey.parse(request.key);
            long ttl = request.ttl == null ? properties.getTtl() : request.ttl;
            boolean failOpen = request.failOpen == null ? properties.isFailOpen() : request.failOpen;
            Object result = engine.execute(new IdempotentContext(key, new IdempotentStrategy(ttl, failOpen)),
                () -> request.payload == null ? Map.of("message", "执行成功") : request.payload);
            return ResponseEntity.ok(Map.of("success", true, "result", result, "key", key.getFullKey()));
        } catch (IllegalArgumentException ex) {
            return error(HttpStatus.BAD_REQUEST, "IDEMPOTENT_INVALID_PARAMETER", "Invalid key format");
        } catch (IdempotentException ex) {
            return error(HttpStatus.CONFLICT, "IDEMPOTENT_CONFLICT", ex.getMessage());
        } catch (Throwable ex) {
            log.error("Idempotent execution failed", ex);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "IDEMPOTENT_INTERNAL_ERROR", "Execution failed");
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code); body.put("message", message); body.put("status", status.value());
        return ResponseEntity.status(status).body(body);
    }

    public static class ExecuteRequest {
        private String key; private Long ttl; private Boolean failOpen; private Object payload;
        private Map<String, Object> bizContext;
        public String getKey() { return key; } public void setKey(String key) { this.key = key; }
        public Long getTtl() { return ttl; } public void setTtl(Long ttl) { this.ttl = ttl; }
        public Boolean getFailOpen() { return failOpen; } public void setFailOpen(Boolean failOpen) { this.failOpen = failOpen; }
        public Object getPayload() { return payload; } public void setPayload(Object payload) { this.payload = payload; }
        public Map<String, Object> getBizContext() { return bizContext; }
        public void setBizContext(Map<String, Object> bizContext) { this.bizContext = bizContext; }
    }
}
