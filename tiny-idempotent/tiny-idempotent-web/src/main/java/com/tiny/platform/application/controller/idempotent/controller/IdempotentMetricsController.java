package com.tiny.platform.application.controller.idempotent.controller;

import com.tiny.platform.application.idempotent.pbac.PbacIdempotentMetricsQueries;
import com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsSnapshot;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 幂等性监控/统计接口
 * 
 * <p>提供统计指标、热点 Key 等监控接口</p>
 * 
 * @author Auto Generated
 * @since 1.0.0
 */
@RestController
@RequestMapping("/metrics/idempotent")
@ConditionalOnWebApplication
public class IdempotentMetricsController {

    private final PbacIdempotentMetricsQueries metricsService;

    public IdempotentMetricsController(PbacIdempotentMetricsQueries metricsService) {
        this.metricsService = metricsService;
    }
    
    /**
     * 获取幂等执行统计
     * GET /metrics/idempotent
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> getMetrics(
            @RequestParam(name = "activeTenantId", required = false) Long activeTenantId) {
        IdempotentMetricsSnapshot snapshot = metricsService.summary(activeTenantId);
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "OK");
        response.put("activeTenantId", activeTenantId);
        response.put("windowMinutes", snapshot.windowMinutes());
        response.put("windowStartEpochMillis", snapshot.windowStartEpochMillis());
        response.put("windowEndEpochMillis", snapshot.windowEndEpochMillis());
        response.put("passCount", snapshot.passCount());
        response.put("hitCount", snapshot.hitCount());
        response.put("successCount", snapshot.successCount());
        response.put("failureCount", snapshot.failureCount());
        response.put("storeErrorCount", snapshot.storeErrorCount());
        response.put("validationRejectCount", snapshot.validationRejectCount());
        response.put("rejectCount", snapshot.rejectCount());
        response.put("totalCheckCount", snapshot.totalCheckCount());
        response.put("conflictRate", snapshot.conflictRate());
        response.put("storageErrorRate", snapshot.storageErrorRate());
        return ResponseEntity.ok(response);
    }
    
    /**
     * 获取热点 Key 统计
     * GET /metrics/idempotent/top-keys
     */
    @GetMapping("/top-keys")
    public ResponseEntity<Map<String, Object>> getTopKeys(
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(name = "activeTenantId", required = false) Long activeTenantId) {
        var prepared = metricsService.topScopes(activeTenantId, limit);
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "OK");
        response.put("activeTenantId", activeTenantId);
        response.put("windowMinutes", prepared.windowMinutes());
        response.put("windowStartEpochMillis", prepared.windowStartEpochMillis());
        response.put("windowEndEpochMillis", prepared.windowEndEpochMillis());
        response.put("limit", limit);
        response.put("topKeys", prepared.rows());
        return ResponseEntity.ok(response);
    }
    
    /**
     * 获取 MQ 幂等消息处理统计
     * GET /metrics/idempotent/mq
     */
    @GetMapping("/mq")
    public ResponseEntity<Map<String, Object>> getMqMetrics(
            @RequestParam(name = "activeTenantId", required = false) Long activeTenantId) {
        IdempotentMetricsSnapshot snapshot = metricsService.mq(activeTenantId);
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "OK");
        response.put("activeTenantId", activeTenantId);
        response.put("windowMinutes", snapshot.windowMinutes());
        response.put("windowStartEpochMillis", snapshot.windowStartEpochMillis());
        response.put("windowEndEpochMillis", snapshot.windowEndEpochMillis());
        response.put("successCount", snapshot.successCount());
        response.put("failureCount", snapshot.failureCount());
        response.put("duplicateRate", snapshot.conflictRate());
        return ResponseEntity.ok(response);
    }
}
