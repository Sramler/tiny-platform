package com.tiny.platform.tenantmanagement.adapter.web;

import com.tiny.web.core.PageResponse;
import com.tiny.platform.tenantmanagement.application.*;
import com.tiny.platform.tenantmanagement.application.dto.*;
import com.tiny.platform.tenantmanagement.application.model.PlatformTemplateDiffResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Native directory, immutable onboarding submission, and provenance-based baseline inspection. */
@RestController
@RequestMapping("/sys/tenants")
public class TenantController {
    private final TenantQueryUseCase queries;private final ObjectProvider<TenantProvisionSubmission> submissions;private final TenantBaselineDiff baselines;
    public TenantController(TenantQueryUseCase queries,ObjectProvider<TenantProvisionSubmission> submissions,TenantBaselineDiff baselines){this.queries=queries;this.submissions=submissions;this.baselines=baselines;}
    public record PrepareRequest(String expectedDefinitionId,java.util.Map<String,Object> input) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void rejectUnknown(String field,Object value){throw new IllegalArgumentException("Unsupported preparation field: "+field);}
    }
    public record CommitRequest(String expectedDefinitionId,String confirmationId) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void rejectUnknown(String field,Object value){throw new IllegalArgumentException("Unsupported confirmation field: "+field);}
    }
    @GetMapping public ResponseEntity<PageResponse<TenantResponseDto>> list(TenantRequestDto query,@PageableDefault Pageable pageable){
        if(pageable.isUnpaged()||pageable.getSort().stream().count()>1||pageable.getSort().stream().anyMatch(order->order.isIgnoreCase()||order.getNullHandling()!=org.springframework.data.domain.Sort.NullHandling.NATIVE))throw new IllegalArgumentException("Bounded canonical tenant page required");
        String property=pageable.getSort().stream().findFirst().map(order->order.getProperty()).orElse(null);boolean ascending=pageable.getSort().stream().findFirst().map(order->order.isAscending()).orElse(true);
        var page=queries.query(query,new TenantQueryUseCase.PageQuery(pageable.getPageNumber(),pageable.getPageSize(),property,ascending));return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PageResponse<>(page.content(),page.totalElements(),page.totalPages(),page.pageNumber(),page.pageSize()));
    }
    @GetMapping("/{id}") public ResponseEntity<TenantResponseDto> get(@PathVariable Long id){return queries.findViewById(id).map(dto->ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(dto)).orElse(ResponseEntity.notFound().build());}
    @PostMapping("/precheck") public ResponseEntity<TenantProvisionSubmission.Prepared> precheck(@RequestBody PrepareRequest command){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(submissions.getObject().prepare(new TenantProvisionSubmission.Prepare(command.expectedDefinitionId(),command.input())));}
    @PostMapping public ResponseEntity<TenantProvisionSubmission.Submitted> create(@RequestBody CommitRequest command){return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(submissions.getObject().submit(new TenantProvisionSubmission.Commit(command.expectedDefinitionId(),command.confirmationId())));}
    @GetMapping("/{id}/platform-template/diff") public ResponseEntity<PlatformTemplateDiffResult> diffPlatformTemplate(@PathVariable Long id){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(baselines.diff(id));}
}
