package com.tiny.platform.infrastructure.export.web;
import com.tiny.platform.infrastructure.export.pbac.ExportTaskQueries;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
public class ExportTaskQueryController {
    private final ExportTaskQueries queries;
    public ExportTaskQueryController(ExportTaskQueries queries){this.queries=queries;}
    @GetMapping("/sys/export/tasks") public ResponseEntity<List<ExportTaskQueries.View>> tenantList(){return response(queries.list(false));}
    @GetMapping("/sys/export/tasks/{taskId}") public ResponseEntity<ExportTaskQueries.View> tenantRead(@PathVariable String taskId){return response(queries.read(false,taskId));}
    @GetMapping("/platform/export/tasks") public ResponseEntity<List<ExportTaskQueries.View>> platformList(){return response(queries.list(true));}
    @GetMapping("/platform/export/tasks/{taskId}") public ResponseEntity<ExportTaskQueries.View> platformRead(@PathVariable String taskId){return response(queries.read(true,taskId));}
    private static <T> ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Void> invalid(){return ResponseEntity.badRequest().build();}
}
