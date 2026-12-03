package com.tiny.platform.application.controller.pbac;

import com.tiny.platform.accesscontrol.adapter.web.api.WorkloadSourceUseCase;
import org.springframework.web.bind.annotation.*;

/** Native request authentication, configured HTTP binding and final use-case authorization all apply. */
@RestController
@RequestMapping("/platform/workload-sources")
public final class WorkloadSourceController {
    private final WorkloadSourceUseCase service;
    public WorkloadSourceController(WorkloadSourceUseCase service) { this.service=service; }
    @GetMapping public java.util.List<WorkloadSourceUseCase.Proposal> list() { return service.list(); }
    @GetMapping("/workloads") public WorkloadSourceUseCase.Catalogue workloads(
            @RequestParam String targetScopeType,@RequestParam(required=false) Long targetScopeId) {
        final WorkloadSourceUseCase.CatalogueScope scope;
        try { scope=new WorkloadSourceUseCase.CatalogueScope(targetScopeType,targetScopeId); }
        catch(IllegalArgumentException invalid) { throw new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.BAD_REQUEST,"Explicit canonical catalogue target scope required",invalid); }
        return service.workloads(scope);
    }
    @PostMapping("/proposals") public WorkloadSourceUseCase.Proposal propose(@RequestBody WorkloadSourceUseCase.Propose command) { return service.propose(command); }
    @GetMapping("/proposals/{id}") public WorkloadSourceUseCase.Proposal detail(@PathVariable String id) { return service.detail(id); }
    @PostMapping("/proposals/{id}/approve") public WorkloadSourceUseCase.Receipt approve(@PathVariable String id,@RequestBody WorkloadSourceUseCase.Approve command) { return service.approve(id,command); }
    @PostMapping("/revoke") public WorkloadSourceUseCase.Receipt revoke(@RequestBody WorkloadSourceUseCase.Revoke command) { return service.revoke(command); }
}
