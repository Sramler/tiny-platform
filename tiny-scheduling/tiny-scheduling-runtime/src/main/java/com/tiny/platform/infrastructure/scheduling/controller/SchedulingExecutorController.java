package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingExecutorQueries;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
public final class SchedulingExecutorController {
    private final PbacSchedulingExecutorQueries queries;
    public SchedulingExecutorController(PbacSchedulingExecutorQueries queries){this.queries=queries;}
    @GetMapping("/platform/scheduling/executors") public ResponseEntity<List<Map<String,Object>>> platform(){return response(true);}
    @GetMapping("/sys/scheduling/executors") public ResponseEntity<List<Map<String,Object>>> tenant(){return response(false);}
    private ResponseEntity<List<Map<String,Object>>> response(boolean platform){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.list(platform));}
}
