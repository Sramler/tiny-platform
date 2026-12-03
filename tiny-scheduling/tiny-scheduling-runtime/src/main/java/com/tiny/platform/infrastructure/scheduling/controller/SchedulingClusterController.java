package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingClusterQueries;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingClusterController {
    private final PbacSchedulingClusterQueries queries;
    public SchedulingClusterController(PbacSchedulingClusterQueries queries){this.queries=queries;}
    @GetMapping("/platform/scheduling/cluster") public ResponseEntity<Map<String,Object>> read(){return ResponseEntity.ok().header("Cache-Control","no-store").body(queries.read());}
}
