package com.tiny.platform.application.oauth.workflow.model;

import com.tiny.platform.infrastructure.workflow.service.ProcessModelService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/process/models")
@ConditionalOnProperty(prefix = "camunda.bpm", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ProcessModelController {

    private final ProcessModelService processModelService;

    public ProcessModelController(ProcessModelService processModelService) {
        this.processModelService = processModelService;
    }

    @GetMapping
    public ResponseEntity<ProcessModelPage<ProcessModelSummary>> list(
            @org.springframework.web.bind.annotation.RequestParam(required=false) String name,
            @org.springframework.web.bind.annotation.RequestParam(required=false) String modelKey,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="20") int size) {
        return ResponseEntity.ok(processModelService.listCurrentScope(new com.tiny.platform.workflow.api.WorkflowModelQuery(name,modelKey,page,size)));
    }

    @GetMapping("/groups")
    public ResponseEntity<ProcessModelPage<ProcessModelGroupSummary>> listGroups(
            @org.springframework.web.bind.annotation.RequestParam(required=false) String name,
            @org.springframework.web.bind.annotation.RequestParam(required=false) String modelKey,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="20") int size) {
        return ResponseEntity.ok(processModelService.listGroupsCurrentScope(new com.tiny.platform.workflow.api.WorkflowModelQuery(name,modelKey,page,size)));
    }

    @PostMapping
    public ResponseEntity<ProcessModelDto> create(
        @Valid @RequestBody ProcessModelRequests.Create request
    ) {
        return ResponseEntity.ok(processModelService.create(request));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProcessModelDto> get(@PathVariable("id") Long id) {
        return ResponseEntity.ok(processModelService.getCurrentScope(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ProcessModelDto> update(
        @PathVariable("id") Long id,
        @Valid @RequestBody ProcessModelRequests.Update request
    ) {
        return ResponseEntity.ok(processModelService.update(id, request));
    }

    @PostMapping("/{id}/validate")
    public ResponseEntity<ProcessModelValidationResponse> validate(@PathVariable("id") Long id) {
        return ResponseEntity.ok(processModelService.validate(id));
    }

    @PostMapping("/{id}/deploy")
    public ResponseEntity<ProcessModelDeployResponse> deploy(
        @PathVariable("id") Long id
    ) {
        return ResponseEntity.ok(processModelService.deploy(id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") Long id) {
        processModelService.delete(id);
        return ResponseEntity.noContent().build();
    }

}
