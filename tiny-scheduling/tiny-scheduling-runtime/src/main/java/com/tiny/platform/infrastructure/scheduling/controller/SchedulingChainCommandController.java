package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingChainCommands;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingChainCommandController {
    private final SchedulingChainCommands commands;
    public SchedulingChainCommandController(SchedulingChainCommands commands){this.commands=commands;}
    @PostMapping("/sys/scheduling/chains") public ResponseEntity<SchedulingChainCommands.Result> sysCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"create",null,command));}
    @PutMapping("/sys/scheduling/chains/{id}") public ResponseEntity<SchedulingChainCommands.Result> sysUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"update",id,command));}
    @DeleteMapping("/sys/scheduling/chains/{id}") public ResponseEntity<SchedulingChainCommands.Result> sysDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,"delete",id,command));}
    @PostMapping("/platform/scheduling/chains") public ResponseEntity<SchedulingChainCommands.Result> platformCreate(@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"create",null,command));}
    @PutMapping("/platform/scheduling/chains/{id}") public ResponseEntity<SchedulingChainCommands.Result> platformUpdate(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"update",id,command));}
    @DeleteMapping("/platform/scheduling/chains/{id}") public ResponseEntity<SchedulingChainCommands.Result> platformDelete(@PathVariable String id,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,"delete",id,command));}
}
