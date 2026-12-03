package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.service.AuthenticationAuditSummary;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.*;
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
public abstract class AuthenticationAuditQueryController {
    private final AuthenticationAuditQueries queries;
    private final Domain domain;
    protected AuthenticationAuditQueryController(AuthenticationAuditQueries queries,Domain domain) {
        this.queries=Objects.requireNonNull(queries);this.domain=Objects.requireNonNull(domain);
    }
    public record Filters(Long tenantId,Long userId,String username,String eventType,Boolean success,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        AuthenticationAuditQuery query(){return new AuthenticationAuditQuery(tenantId,userId,username,
            eventType==null?null:eventType.strip().toUpperCase(Locale.ROOT),success,startTime,endTime);}
    }
    @GetMapping
    public ResponseEntity<Page<Entry>> list(@ModelAttribute Filters filters,
        @PageableDefault(size=20,sort="createdAt",direction=Sort.Direction.DESC) Pageable pageable) {
        validatePage(pageable);return ResponseEntity.ok(call(()->page(queries.list(domain,filters.query(),pageable.getPageNumber(),pageable.getPageSize()))));
    }
    @GetMapping("/summary")
    public ResponseEntity<AuthenticationAuditSummary> summary(@ModelAttribute Filters filters) {
        return ResponseEntity.ok(call(()->queries.summary(domain,filters.query())));
    }
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@ModelAttribute Filters filters,@RequestParam(required=false)String reason,@RequestParam(required=false)String ticketId) {
        byte[] body=call(()->queries.export(domain,filters.query(),reason,ticketId,AuditCsvExportSupport::authenticationBytes));
        return ResponseEntity.ok().header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,AuditCsvExportSupport.buildAttachmentHeader("authentication-audit"))
            .contentType(AuditCsvExportSupport.CSV_MEDIA_TYPE).body(body);
    }
    private static Page<Entry> page(Result result) {return new PageImpl<>(result.records(),PageRequest.of(result.page(),result.size(),Sort.by(Sort.Direction.DESC,"createdAt","id")),result.total());}
    private static void validatePage(Pageable page) {
        if(page.isUnpaged()||page.getSort().stream().anyMatch(order->order.getDirection()!=Sort.Direction.DESC||!Set.of("createdAt","id").contains(order.getProperty())))
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,"审计仅支持按时间和 ID 倒序分页");
    }
    private static <T>T call(Supplier<T> operation) {
        try{return operation.get();}catch(IllegalArgumentException|AuthenticationAuditQueries.BudgetExceeded invalid){
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,invalid.getMessage());
        }
    }
}
