package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.*;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingChainVersionController {
    private final SchedulingChainVersionQueries queries;
    public SchedulingChainVersionController(SchedulingChainVersionQueries queries){this.queries=queries;}
    @GetMapping("/sys/scheduling/chains/{chainId}/versions") public ResponseEntity<SchedulingChainVersionQueries.Page> sysList(@PathVariable String chainId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(false,chainId,page,size));}
    @GetMapping("/sys/scheduling/chains/{chainId}/versions/{versionId}") public ResponseEntity<SchedulingChainVersionQueries.Detail> sysRead(@PathVariable String chainId,@PathVariable String versionId){return response(queries.read(false,chainId,versionId));}
    @GetMapping("/platform/scheduling/chains/{chainId}/versions") public ResponseEntity<SchedulingChainVersionQueries.Page> platformList(@PathVariable String chainId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(true,chainId,page,size));}
    @GetMapping("/platform/scheduling/chains/{chainId}/versions/{versionId}") public ResponseEntity<SchedulingChainVersionQueries.Detail> platformRead(@PathVariable String chainId,@PathVariable String versionId){return response(queries.read(true,chainId,versionId));}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
