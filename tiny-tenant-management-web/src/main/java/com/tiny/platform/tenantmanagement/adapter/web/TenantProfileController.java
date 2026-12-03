package com.tiny.platform.tenantmanagement.adapter.web;

import com.tiny.platform.tenantmanagement.application.TenantProfileCommands;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/sys/tenants")
public final class TenantProfileController {
    private final TenantProfileCommands commands;
    public TenantProfileController(TenantProfileCommands commands){this.commands=commands;}
    @GetMapping("/{id}/edit")
    public ResponseEntity<com.tiny.platform.tenantmanagement.application.dto.TenantResponseDto> readForEdit(@PathVariable("id") Long id){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(commands.readForEdit(id));
    }
    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@PathVariable("id") Long id,@RequestBody Map<String,Object> fields){
        if(!fields.keySet().equals(java.util.Set.of("expectedRevision","changes"))||!(fields.get("expectedRevision") instanceof String revision)||!(fields.get("changes") instanceof Map<?,?> raw))throw new IllegalArgumentException("Explicit revision and changes required");
        var changes=new java.util.LinkedHashMap<String,Object>();
        raw.forEach((key,value)->{if(!(key instanceof String name))throw new IllegalArgumentException("Field name required");changes.put(name,value);});
        commands.update(id,new TenantProfileCommands.Update(revision,changes));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String,String>> invalid(){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error","invalid_tenant_profile"));}
}
