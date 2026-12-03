package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.TenantBaselineSelection;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
public final class TenantBaselineSelectionController {
    private final TenantBaselineSelection selection;
    public TenantBaselineSelectionController(TenantBaselineSelection selection){this.selection=selection;}
    @GetMapping("/platform/tenant-baselines") public ResponseEntity<TenantBaselineSelection.Page> list(@RequestParam(name="page",defaultValue="0")int page,@RequestParam(name="size",defaultValue="20")int size){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(selection.list(page,size));}
    @GetMapping("/platform/tenant-baselines/{id}") public ResponseEntity<TenantBaselineSelection.Definition> read(@PathVariable("id")String id,@RequestParam("version")String version){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(selection.read(id,version));}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error","invalid_tenant_baseline_selection"));}
}
