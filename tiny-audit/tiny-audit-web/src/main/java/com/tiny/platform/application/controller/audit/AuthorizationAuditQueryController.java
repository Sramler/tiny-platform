package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.*;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;

/** Shared HTTP projection with a code-owned domain; subclasses own distinct routes. */
public abstract class AuthorizationAuditQueryController {
    private final AuthorizationAuditQueries queries;
    private final Domain domain;
    protected AuthorizationAuditQueryController(AuthorizationAuditQueries queries,Domain domain) {
        this.queries=Objects.requireNonNull(queries);this.domain=Objects.requireNonNull(domain);
    }
    public record Filters(Long tenantId,String eventType,Long actorUserId,Long targetUserId,String result,
        String resourcePermission,String detailReason,String carrierType,Integer requirementGroup,String decision,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        AuthorizationAuditQuery query(){return new AuthorizationAuditQuery(tenantId,upper(eventType),actorUserId,targetUserId,upper(result),
            resourcePermission,detailReason,carrierType,requirementGroup,decision,startTime,endTime);}
        private static String upper(String value){return value==null?null:value.strip().toUpperCase(Locale.ROOT);}
    }
    @GetMapping
    public ResponseEntity<Page<Entry>> list(@ModelAttribute Filters filters,
        @PageableDefault(size=20,sort="createdAt",direction=Sort.Direction.DESC) Pageable pageable) {
        validatePage(pageable);return ResponseEntity.ok(call(()->page(queries.list(domain,filters.query(),pageable.getPageNumber(),pageable.getPageSize()))));
    }
    @GetMapping("/summary")
    public ResponseEntity<AuthorizationAuditSummary> summary(@ModelAttribute Filters filters) {
        return ResponseEntity.ok(call(()->queries.summary(domain,filters.query())));
    }
    @GetMapping("/by-event-type")
    public ResponseEntity<Page<Entry>> byEvent(@RequestParam String eventType,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size) {
        return ResponseEntity.ok(call(()->page(queries.byEvent(domain,eventType,page,size))));
    }
    @GetMapping("/by-user/{userId}")
    public ResponseEntity<List<Entry>> byUser(@PathVariable long userId) {return ResponseEntity.ok(call(()->queries.byUser(domain,userId)));}
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@ModelAttribute Filters filters,@RequestParam(required=false)String reason,@RequestParam(required=false)String ticketId) {
        byte[] body=call(()->queries.export(domain,filters.query(),reason,ticketId,AuditCsvExportSupport::authorizationBytes));
        return ResponseEntity.ok().header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,AuditCsvExportSupport.buildAttachmentHeader("authorization-audit"))
            .contentType(AuditCsvExportSupport.CSV_MEDIA_TYPE).body(body);
    }
    private static Page<Entry> page(Result result) {return new PageImpl<>(result.records(),PageRequest.of(result.page(),result.size(),Sort.by(Sort.Direction.DESC,"createdAt","id")),result.total());}
    private static void validatePage(Pageable page) {
        if(page.isUnpaged()||page.getSort().stream().anyMatch(order->order.getDirection()!=Sort.Direction.DESC||!Set.of("createdAt","id").contains(order.getProperty())))
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,"审计仅支持按时间和 ID 倒序分页");
    }
    private static <T>T call(Supplier<T> operation) {
        try{return operation.get();}catch(IllegalArgumentException|AuthorizationAuditQueries.BudgetExceeded invalid){
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,invalid.getMessage());
        }
    }
}
