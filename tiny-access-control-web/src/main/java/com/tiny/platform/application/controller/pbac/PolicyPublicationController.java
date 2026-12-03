package com.tiny.platform.application.controller.pbac;

import com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase;
import com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase.Proposal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/platform/policies/proposals")
public final class PolicyPublicationController {
    public record ProposalRequest(long expectedEpoch, String document) {}
    public record ApprovalRequest(String reviewedDigest) {}
    private final PolicyPublicationUseCase service;
    public PolicyPublicationController(PolicyPublicationUseCase service) { this.service = service; }
    @PostMapping
    public ResponseEntity<Proposal> propose(@RequestBody ProposalRequest request) {
        return ResponseEntity.status(201).body(service.propose(request.expectedEpoch(), request.document()));
    }
    @GetMapping
    public PolicyPublicationUseCase.ProposalPage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.list(page, size);
    }
    @GetMapping("/{id}")
    public Proposal detail(@PathVariable String id) { return service.detail(id); }
    @PostMapping("/{id}/approve")
    public ResponseEntity<Void> approve(@PathVariable String id, @RequestBody ApprovalRequest request) {
        service.approve(id, request.reviewedDigest());
        return ResponseEntity.noContent().build();
    }
}
