package com.tiny.platform.application.controller.resource;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/navigation/ui-actions")
public final class UiActionNavigationController {
    private final PbacUiActionNavigation service;
    public UiActionNavigationController(PbacUiActionNavigation service){this.service=service;}
    @GetMapping public ResponseEntity<PbacUiActionNavigation.Snapshot> read(@RequestParam String pagePath){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(pagePath));}
}
