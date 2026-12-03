package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.*;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingChainViewportController {
    private final SchedulingChainViewportCommands commands;
    public SchedulingChainViewportController(SchedulingChainViewportCommands commands){this.commands=commands;}
    @PutMapping("/sys/scheduling/chains/{chainId}/versions/{versionId}/viewport") public ResponseEntity<SchedulingChainViewportCommands.Result> tenant(@PathVariable String chainId,@PathVariable String versionId,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(false,chainId,versionId,command));}
    @PutMapping("/platform/scheduling/chains/{chainId}/versions/{versionId}/viewport") public ResponseEntity<SchedulingChainViewportCommands.Result> platform(@PathVariable String chainId,@PathVariable String versionId,@RequestBody JsonNode command){return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.execute(true,chainId,versionId,command));}
}
