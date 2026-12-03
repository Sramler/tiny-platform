package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingAuditQueries;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingAuditController {
    private final SchedulingAuditQueries queries;
    public SchedulingAuditController(SchedulingAuditQueries queries){this.queries=queries;}
    @GetMapping("/sys/scheduling/audits") public ResponseEntity<SchedulingAuditQueries.Page> tenantList(@RequestParam(required=false)String objectType,@RequestParam(required=false)String action,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(false,objectType,action,page,size));}
    @GetMapping("/platform/scheduling/audits") public ResponseEntity<SchedulingAuditQueries.Page> platformList(@RequestParam(required=false)String objectType,@RequestParam(required=false)String action,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(true,objectType,action,page,size));}
    @GetMapping("/sys/scheduling/audits/{id}") public ResponseEntity<SchedulingAuditQueries.Detail> tenantRead(@PathVariable String id){return response(queries.read(false,id));}
    @GetMapping("/platform/scheduling/audits/{id}") public ResponseEntity<SchedulingAuditQueries.Detail> platformRead(@PathVariable String id){return response(queries.read(true,id));}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
