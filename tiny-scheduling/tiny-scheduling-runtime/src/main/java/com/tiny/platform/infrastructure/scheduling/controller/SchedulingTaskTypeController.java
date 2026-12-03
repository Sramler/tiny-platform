package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingTaskTypeQueries;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingTaskTypeController {
    private final SchedulingTaskTypeQueries queries;
    public SchedulingTaskTypeController(SchedulingTaskTypeQueries queries){this.queries=queries;}
    @GetMapping("/sys/scheduling/task-types") public ResponseEntity<SchedulingTaskTypeQueries.Page> tenantList(@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(false,code,name,page,size));}
    @GetMapping("/platform/scheduling/task-types") public ResponseEntity<SchedulingTaskTypeQueries.Page> platformList(@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(true,code,name,page,size));}
    @GetMapping("/sys/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeQueries.Detail> tenantRead(@PathVariable String id){return response(queries.read(false,id));}
    @GetMapping("/platform/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeQueries.Detail> platformRead(@PathVariable String id){return response(queries.read(true,id));}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
