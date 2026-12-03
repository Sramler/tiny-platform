package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingChainQueries;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingChainController {
    private final SchedulingChainQueries queries;
    public SchedulingChainController(SchedulingChainQueries queries){this.queries=queries;}
    @GetMapping("/sys/scheduling/chains") public ResponseEntity<SchedulingChainQueries.Page> tenantList(@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(false,code,name,page,size));}
    @GetMapping("/platform/scheduling/chains") public ResponseEntity<SchedulingChainQueries.Page> platformList(@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(true,code,name,page,size));}
    @GetMapping("/sys/scheduling/chains/{id}") public ResponseEntity<SchedulingChainQueries.Detail> tenantRead(@PathVariable String id){return response(queries.read(false,id));}
    @GetMapping("/platform/scheduling/chains/{id}") public ResponseEntity<SchedulingChainQueries.Detail> platformRead(@PathVariable String id){return response(queries.read(true,id));}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
