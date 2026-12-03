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
@RequestMapping("/sys/ui-actions")
public class UiActionController {
    private final PbacCarrierAdministration service;
    public UiActionController(PbacCarrierAdministration service){this.service=service;}
    @GetMapping public Object list(@ModelAttribute CarrierCommands.Query query,@RequestParam(defaultValue="false") boolean paged,
                                   @RequestParam(required=false) String identifier) {
        if (identifier == null) return paged ? service.page(CarrierKind.UI_ACTION,query) : service.list(CarrierKind.UI_ACTION,query);
        var result = service.findUiActions(query, identifier, paged);
        return paged ? result : result.content();
    }
    @GetMapping("/{id}") public CarrierView detail(@PathVariable long id){return service.detail(CarrierKind.UI_ACTION,id);}
    @GetMapping("/{id}/edit") public CarrierView editDetail(@PathVariable long id){return service.editDetail(CarrierKind.UI_ACTION,id);}
    @PostMapping public Map<String,Long> create(@RequestBody CarrierCommands.UiAction definition){return Map.of("id",service.create(CarrierKind.UI_ACTION,definition));}
    @PutMapping("/{id}") public ResponseEntity<Void> update(@PathVariable long id,@RequestBody CarrierCommands.UiAction definition){service.update(CarrierKind.UI_ACTION,id,definition);return ResponseEntity.noContent().build();}
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable long id){service.delete(CarrierKind.UI_ACTION,id);return ResponseEntity.noContent().build();}
    @PostMapping("/batch/delete") public ResponseEntity<Void> delete(@RequestBody CarrierCommands.Batch command){service.delete(CarrierKind.UI_ACTION,command);return ResponseEntity.noContent().build();}
    @GetMapping("/{id}/requirements") public com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView requirements(@PathVariable long id){return service.requirements(CarrierKind.UI_ACTION,id);}
    @PutMapping("/{id}/requirements") public ResponseEntity<Void> requirements(@PathVariable long id,@RequestBody ResourceRequirements requirements){service.requirements(CarrierKind.UI_ACTION,id,requirements);return ResponseEntity.noContent().build();}
    @GetMapping("/{id}/api-dependencies") public com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.View dependencies(@PathVariable long id){return service.dependencies(id);}
    @PutMapping("/{id}/api-dependencies") public ResponseEntity<Void> dependencies(@PathVariable long id,@RequestBody com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change command){service.dependencies(id,command);return ResponseEntity.noContent().build();}

}
