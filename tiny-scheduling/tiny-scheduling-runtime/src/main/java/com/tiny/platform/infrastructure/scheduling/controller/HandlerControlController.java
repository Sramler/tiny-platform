package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.service.*;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;
/** Native Handler commands keep stable actors, complete intent and original durable authority. */
@RestController
@RequestMapping("/scheduling/execution-log/{instanceId}/control")
public class HandlerControlController {
    private final SchedulingRuntimeQueries queries;private final ObjectProvider<HandlerControlService> control;private final ObjectProvider<HandlerResultDispositionService> dispositions;
    private static final ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(1024).build()).build()).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public HandlerControlController(SchedulingRuntimeQueries queries,ObjectProvider<HandlerControlService> control,ObjectProvider<HandlerResultDispositionService> dispositions){this.queries=queries;this.control=control;this.dispositions=dispositions;}
    private static long id(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}")||new java.math.BigInteger(value).compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE))>0)throw new IllegalArgumentException("Canonical instance identifier required");return Long.parseLong(value);}
    @GetMapping public HandlerControlService.Status status(@PathVariable String instanceId){long target=id(instanceId);return queries.withLogAccess(instanceId,()->{var service=control.getIfAvailable();var physical=service==null?HandlerControlService.Status.unavailable(false,"执行控制未启用"):service.status(target,TenantContext.getActiveTenantId());var disposition=dispositions.getIfAvailable();return disposition==null?physical:disposition.status(target,TenantContext.getActiveTenantId(),physical);});}
    @PostMapping public ResponseEntity<HandlerControlService.Status> command(@PathVariable String instanceId,@RequestBody String document){
        long target=id(instanceId);if(document==null||document.length()>4096)throw new IllegalArgumentException("Control command exceeds budget");
        var body=JSON.readTree(document);
        if(body.isObject() && (body.has("resultDisposition") || com.tiny.platform.authorization.contracts.SchedulingOperationContracts.DISCARD_RESULT_COMMAND.equals(body.path("action").asText()))){
            var keys=java.util.List.of("commandId","action","expectedVersion","reason","resultDisposition","expectedAttempt","expectedExecutionEpoch","expectedReconcileRevision","expectedResultDigest");
            if(body.size()!=keys.size() || keys.stream().anyMatch(key->!body.has(key)||!body.get(key).isTextual()))throw new IllegalArgumentException("Complete result disposition snapshot required");
            var request=new HandlerResultDispositionService.Request(java.util.UUID.fromString(body.get("commandId").asText()),body.get("action").asText(),body.get("resultDisposition").asText(),body.get("expectedVersion").asText(),body.get("reason").asText(),body.get("expectedAttempt").asText(),body.get("expectedExecutionEpoch").asText(),body.get("expectedReconcileRevision").asText(),body.get("expectedResultDigest").asText());
            Long actor=CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());if(actor==null||actor<=0)throw new org.springframework.security.access.AccessDeniedException("Stable control actor required");
            var service=dispositions.getIfAvailable();if(service==null)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("结果处置服务不可用");
            service.discard(target,TenantContext.getActiveTenantId(),request);
            return ResponseEntity.ok(status(instanceId));
        }
        if(!body.isObject()||body.size()!=4||!body.has("commandId")||!body.has("action")||!body.has("expectedVersion")||!body.has("reason"))throw new IllegalArgumentException("Complete native control command required");
        for(String key:java.util.List.of("commandId","action","expectedVersion","reason"))if(!body.get(key).isTextual())throw new IllegalArgumentException("Control command text fields required");
        var request=JSON.treeToValue(body,HandlerControlService.Request.class);request.expected();if(request.commandId()==null||request.action()==null||request.reason()==null||request.reason().isBlank()||request.reason().length()>512)throw new IllegalArgumentException("Invalid native control command");
        Long actor=CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());if(actor==null||actor<=0)throw new org.springframework.security.access.AccessDeniedException("Stable control actor required");
        var service=control.getIfAvailable();if(service==null)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("执行控制未启用");return ResponseEntity.accepted().body(service.command(target,TenantContext.getActiveTenantId(),request,actor.toString()));
    }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<java.util.Map<String,String>> invalid(IllegalArgumentException failure){return ResponseEntity.badRequest().body(java.util.Map.of("error","INVALID_NATIVE_CONTROL_COMMAND"));}
}
