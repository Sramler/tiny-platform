package com.tiny.platform.infrastructure.idempotent.starter.controller;

import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentContext;
import com.tiny.platform.infrastructure.idempotent.core.engine.IdempotentEngine;
import com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey;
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
import java.util.UUID;

@RestController
@RequestMapping("/idempotent")
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = "tiny.idempotent.http-api", name = "enabled", havingValue = "true")
public class IdempotentTokenController {
    private static final Logger log = LoggerFactory.getLogger(IdempotentTokenController.class);
    private final IdempotentEngine engine;
    private final IdempotentProperties properties;

    public IdempotentTokenController(IdempotentEngine engine, IdempotentProperties properties) {
        this.engine = engine;
        this.properties = properties;
    }

    @RequestMapping(path = "/token", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<?> getToken(@RequestParam(required = false) String scope) {
        try {
            IdempotentKey key = IdempotentKey.of("http", scope == null ? "default" : scope,
                UUID.randomUUID().toString().replace("-", ""));
            IdempotentContext context = engine.process(key, properties.getTtl(), properties.isFailOpen());
            return ResponseEntity.ok(Map.of("success", true, "token", key.getFullKey(),
                "ttl", properties.getTtl(), "expireAt", context.getExpireAt()));
        } catch (Exception ex) {
            log.error("Failed to create idempotent token", ex);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "IDEMPOTENT_INTERNAL_ERROR", "Unable to create token");
        }
    }

    @PostMapping("/validate")
    public ResponseEntity<?> validateToken(@RequestBody Map<String, String> request) {
        String token = request.get("token");
        if (token == null || token.isBlank()) return missingToken();
        try {
            return ResponseEntity.ok(Map.of("success", true, "valid", engine.exists(IdempotentKey.parse(token)), "token", token));
        } catch (IllegalArgumentException ex) {
            return error(HttpStatus.BAD_REQUEST, "IDEMPOTENT_INVALID_PARAMETER", "Invalid token format");
        } catch (Exception ex) {
            log.error("Failed to validate idempotent token", ex);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "IDEMPOTENT_INTERNAL_ERROR", "Unable to validate token");
        }
    }

    @PostMapping("/release")
    public ResponseEntity<?> releaseToken(@RequestBody Map<String, String> request) {
        String token = request.get("token");
        if (token == null || token.isBlank()) return missingToken();
        try {
            engine.delete(IdempotentKey.parse(token));
            return ResponseEntity.ok(Map.of("success", true, "message", "Token 已释放", "token", token));
        } catch (IllegalArgumentException ex) {
            return error(HttpStatus.BAD_REQUEST, "IDEMPOTENT_INVALID_PARAMETER", "Invalid token format");
        } catch (Exception ex) {
            log.error("Failed to release idempotent token", ex);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "IDEMPOTENT_INTERNAL_ERROR", "Unable to release token");
        }
    }

    private static ResponseEntity<?> missingToken() {
        return error(HttpStatus.BAD_REQUEST, "IDEMPOTENT_MISSING_PARAMETER", "token must not be blank");
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code); body.put("message", message); body.put("status", status.value());
        return ResponseEntity.status(status).body(body);
    }
}
