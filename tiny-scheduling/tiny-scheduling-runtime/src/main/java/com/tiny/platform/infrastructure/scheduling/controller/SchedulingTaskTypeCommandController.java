package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingTaskTypeCommands;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingTaskTypeCommandController {
    private final SchedulingTaskTypeCommands commands;
    public SchedulingTaskTypeCommandController(SchedulingTaskTypeCommands commands){this.commands=commands;}
    @PostMapping("/sys/scheduling/task-types") public ResponseEntity<SchedulingTaskTypeCommands.Result> sysCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"create",null,command));}
    @PutMapping("/sys/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeCommands.Result> sysUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"update",id,command));}
    @DeleteMapping("/sys/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeCommands.Result> sysDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"delete",id,command));}
    @PostMapping("/platform/scheduling/task-types") public ResponseEntity<SchedulingTaskTypeCommands.Result> platformCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"create",null,command));}
    @PutMapping("/platform/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeCommands.Result> platformUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"update",id,command));}
    @DeleteMapping("/platform/scheduling/task-types/{id}") public ResponseEntity<SchedulingTaskTypeCommands.Result> platformDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"delete",id,command));}
}
