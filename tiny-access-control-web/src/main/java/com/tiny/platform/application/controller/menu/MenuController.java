package com.tiny.platform.application.controller.menu;

import com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService;
import com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeSnapshot;
import com.tiny.platform.infrastructure.auth.resource.dto.ResourceResponseDto;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sys/menus")
public class MenuController {
    private final PbacMenuAdministration administration;
    private final MenuRuntimeTreeService menuRuntimeTreeService;
    public MenuController(PbacMenuAdministration administration, MenuRuntimeTreeService runtime) {
        this.administration = administration;
        this.menuRuntimeTreeService = runtime;
    }
    @GetMapping
    public ResponseEntity<List<MenuView>> getMenus(MenuQuery query) {
        return ResponseEntity.ok(administration.list(query));
    }
    @GetMapping("/tree")
    public ResponseEntity<List<ResourceResponseDto>> getMenuTree(
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            Authentication authentication) {
        MenuRuntimeTreeSnapshot snapshot = menuRuntimeTreeService.loadRuntimeTree(authentication, ifNoneMatch);
        ResponseEntity.BodyBuilder builder = snapshot.notModified()
            ? ResponseEntity.status(304)
            : ResponseEntity.ok();
        builder.eTag(snapshot.etag())
            .cacheControl(CacheControl.noCache().cachePrivate())
            .header("X-Menu-Config-Version", snapshot.menuConfigVersion())
            .header("X-Permissions-Version", snapshot.permissionsVersion())
            .header("X-Menu-Cache-Key", snapshot.cacheKey())
            .header("X-Menu-Cache-Hit", String.valueOf(snapshot.cacheHit()))
            .varyBy(HttpHeaders.AUTHORIZATION, HttpHeaders.COOKIE, "X-Active-Tenant-Id");
        if (snapshot.notModified()) {
            return builder.build();
        }
        return builder.body(snapshot.menus());
    }

    @GetMapping("/tree/all")
    public ResponseEntity<List<MenuView>> getFullMenuTree() { return ResponseEntity.ok(administration.treeAll()); }
    @GetMapping("/{id}")
    public ResponseEntity<MenuView> detail(@PathVariable long id) { return ResponseEntity.ok(administration.detail(id)); }
    @GetMapping("/{id}/edit")
    public ResponseEntity<MenuView> editDetail(@PathVariable long id) { return ResponseEntity.ok(administration.editDetail(id)); }
    @GetMapping("/parent/{parentId}")
    public ResponseEntity<List<MenuView>> getMenusByParentId(@PathVariable("parentId") long parent) { return ResponseEntity.ok(administration.children(parent)); }
    @GetMapping("/check-name")
    public ResponseEntity<Map<String,Boolean>> checkNameExists(@RequestParam("name") String name,@RequestParam(value="excludeId",required=false) Long exclude) { return ResponseEntity.ok(Map.of("exists",administration.nameExists(name,exclude))); }
    @GetMapping("/check-url")
    public ResponseEntity<Map<String,Boolean>> checkUrlExists(@RequestParam("url") String url,@RequestParam(value="excludeId",required=false) Long exclude) { return ResponseEntity.ok(Map.of("exists",administration.urlExists(url,exclude))); }
    @PostMapping
    public ResponseEntity<Map<String,Long>> createMenu(@RequestBody MenuCommands.Mutation command) { return ResponseEntity.ok(Map.of("id",administration.create(command))); }
    @PutMapping("/{id}")
    public ResponseEntity<Void> updateMenu(@PathVariable("id") long id,@RequestBody MenuCommands.Mutation command) { administration.update(id,command); return ResponseEntity.noContent().build(); }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteMenu(@PathVariable("id") long id) { administration.delete(id); return ResponseEntity.noContent().build(); }
    @PostMapping("/batch/delete")
    public ResponseEntity<Void> batchDeleteMenus(@RequestBody MenuCommands.Batch command) { administration.batchDelete(command); return ResponseEntity.noContent().build(); }
    @PutMapping("/{id}/sort")
    public ResponseEntity<Void> updateMenuSort(@PathVariable("id") long id,@RequestBody MenuCommands.Sort command) { administration.sort(id,command); return ResponseEntity.noContent().build(); }
    @GetMapping("/{id}/requirements")
    public ResponseEntity<RequirementsView> requirements(@PathVariable("id") long id) { return ResponseEntity.ok(administration.requirements(id)); }
    @PutMapping("/{id}/requirements")
    public ResponseEntity<Void> requirements(@PathVariable("id") long id,@RequestBody ResourceRequirements command) { administration.requirements(id,command); return ResponseEntity.noContent().build(); }
    @GetMapping("/{id}/api-dependencies")
    public ApiDependencies.View dependencies(@PathVariable("id") long id) { return administration.dependencies(id); }
    @PutMapping("/{id}/api-dependencies")
    public ResponseEntity<Void> dependencies(@PathVariable("id") long id,@RequestBody ApiDependencies.Change command) { administration.dependencies(id,command);return ResponseEntity.noContent().build(); }

    @GetMapping("/{id}/usage-references")
    public MenuUsageReferences.View usageReferences(@PathVariable("id") long id) { return administration.usageReferences(id); }
    @PutMapping("/{id}/usage-references")
    public ResponseEntity<Void> usageReferences(@PathVariable("id") long id,@RequestBody MenuUsageReferences.Change command) { administration.usageReferences(id,command);return ResponseEntity.noContent().build(); }

}
