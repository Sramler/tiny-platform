package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingTaskCommands;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingTaskCommandController {
    private final SchedulingTaskCommands commands;
    public SchedulingTaskCommandController(SchedulingTaskCommands commands){this.commands=commands;}
    @PostMapping("/sys/scheduling/tasks") public ResponseEntity<SchedulingTaskCommands.Result> sysCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"create",null,command));}
    @PutMapping("/sys/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskCommands.Result> sysUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"update",id,command));}
    @DeleteMapping("/sys/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskCommands.Result> sysDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"delete",id,command));}
    @PostMapping("/platform/scheduling/tasks") public ResponseEntity<SchedulingTaskCommands.Result> platformCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"create",null,command));}
    @PutMapping("/platform/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskCommands.Result> platformUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"update",id,command));}
    @DeleteMapping("/platform/scheduling/tasks/{id}") public ResponseEntity<SchedulingTaskCommands.Result> platformDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"delete",id,command));}
}
