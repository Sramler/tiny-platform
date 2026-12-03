package com.tiny.platform.application.controller.resource;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierView;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/sys/api-endpoints")
public class ApiEndpointController {
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    private final PbacCarrierAdministration service;
    private final com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menus;
    public ApiEndpointController(PbacCarrierAdministration service,com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menus,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.service=service;this.menus=menus;this.registry=java.util.Objects.requireNonNull(registry);}
    @ExceptionHandler(java.util.ConcurrentModificationException.class) public ResponseEntity<?> verificationConflict(java.util.ConcurrentModificationException failure){return ResponseEntity.status(409).body(Map.of("code","OPERATION_VERIFICATION_CHANGED","message",failure.getMessage()));}
    @GetMapping("/{id}/operation-verification") public com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Configuration operationVerification(@PathVariable long id,@RequestParam String action){return com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Configuration.of(service.operationVerification(id,action),registry);}
    @PutMapping("/{id}/operation-verification") public com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement operationVerification(@PathVariable long id,@RequestBody com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement desired){return service.operationVerification(id,desired);}
    @GetMapping("/{id}/dependents") public com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependents dependents(@PathVariable long id){return menus.apiDependents(id);}
    @GetMapping public Object list(@ModelAttribute CarrierCommands.Query query,@RequestParam(defaultValue="false") boolean paged){return paged?service.page(CarrierKind.API_ENDPOINT,query):service.list(CarrierKind.API_ENDPOINT,query);}
    @GetMapping("/{id}") public CarrierView detail(@PathVariable long id){return service.detail(CarrierKind.API_ENDPOINT,id);}
    @GetMapping("/{id}/edit") public CarrierView editDetail(@PathVariable long id){return service.editDetail(CarrierKind.API_ENDPOINT,id);}
    @PostMapping public Map<String,Long> create(@RequestBody CarrierCommands.ApiEndpoint definition){return Map.of("id",service.create(CarrierKind.API_ENDPOINT,definition));}
    @PutMapping("/{id}") public ResponseEntity<Void> update(@PathVariable long id,@RequestBody CarrierCommands.ApiEndpoint definition){service.update(CarrierKind.API_ENDPOINT,id,definition);return ResponseEntity.noContent().build();}
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable long id){service.delete(CarrierKind.API_ENDPOINT,id);return ResponseEntity.noContent().build();}
    @PostMapping("/batch/delete") public ResponseEntity<Void> delete(@RequestBody CarrierCommands.Batch command){service.delete(CarrierKind.API_ENDPOINT,command);return ResponseEntity.noContent().build();}
    @GetMapping("/{id}/requirements") public com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView requirements(@PathVariable long id){return service.requirements(CarrierKind.API_ENDPOINT,id);}
    @PutMapping("/{id}/requirements") public ResponseEntity<Void> requirements(@PathVariable long id,@RequestBody ResourceRequirements requirements){service.requirements(CarrierKind.API_ENDPOINT,id,requirements);return ResponseEntity.noContent().build();}
}
