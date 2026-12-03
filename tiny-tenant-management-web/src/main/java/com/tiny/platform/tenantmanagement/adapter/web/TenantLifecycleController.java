package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.TenantLifecycleCommands;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/tenants")
public final class TenantLifecycleController {
    private final TenantLifecycleCommands commands;
    public TenantLifecycleController(TenantLifecycleCommands commands){this.commands=commands;}
    @PostMapping("/{id}/freeze") public ResponseEntity<Void> freeze(@PathVariable("id") Long id){return execute(id,"freeze");}
    @PostMapping("/{id}/unfreeze") public ResponseEntity<Void> unfreeze(@PathVariable("id") Long id){return execute(id,"unfreeze");}
    @PostMapping("/{id}/decommission") public ResponseEntity<Void> decommission(@PathVariable("id") Long id){return execute(id,"decommission");}
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable("id") Long id){return execute(id,"delete");}
    @PostMapping("/batch-delete") public ResponseEntity<Void> deleteBatch(@RequestBody java.util.Map<String,Object> body){
        if(body.size()!=1||!(body.get("ids") instanceof java.util.List<?> ids))throw new IllegalArgumentException("Exact ids array required");
        commands.deleteBatch(ids.stream().map(TenantLifecycleController::canonicalId).toList());return ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build();
    }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<java.util.Map<String,String>> invalidCommand(){return ResponseEntity.badRequest().cacheControl(org.springframework.http.CacheControl.noStore()).body(java.util.Map.of("error","Invalid tenant lifecycle command"));}
    private static Long canonicalId(Object value){
        if(value instanceof Long id)return id;if(value instanceof Integer id)return id.longValue();
        if(value instanceof String text&&text.matches("[1-9][0-9]{0,18}")){try{return Long.valueOf(text);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Target ID out of range");}}
        throw new IllegalArgumentException("Canonical positive target ID required");
    }
    private ResponseEntity<Void> execute(Long id,String command){commands.execute(id,command);return ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build();}
}
