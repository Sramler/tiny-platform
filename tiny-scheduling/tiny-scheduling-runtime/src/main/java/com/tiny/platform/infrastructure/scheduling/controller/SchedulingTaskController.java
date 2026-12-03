package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingTaskQueries;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingTaskController {
    private final SchedulingTaskQueries queries;
    public SchedulingTaskController(SchedulingTaskQueries queries){this.queries=queries;}
    @GetMapping("/sys/scheduling/tasks") public ResponseEntity<SchedulingTaskQueries.Page> tenantList(@RequestParam(required=false)String typeId,@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(false,typeId,code,name,page,size));}
    @GetMapping("/platform/scheduling/tasks") public ResponseEntity<SchedulingTaskQueries.Page> platformList(@RequestParam(required=false)String typeId,@RequestParam(required=false)String code,@RequestParam(required=false)String name,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return response(queries.list(true,typeId,code,name,page,size));}
    @GetMapping("/sys/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskQueries.Detail> tenantRead(@PathVariable String id){return response(queries.read(false,id));}
    @GetMapping("/platform/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskQueries.Detail> platformRead(@PathVariable String id){return response(queries.read(true,id));}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
