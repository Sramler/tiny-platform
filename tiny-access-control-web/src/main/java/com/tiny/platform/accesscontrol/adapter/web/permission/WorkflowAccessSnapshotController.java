package com.tiny.platform.accesscontrol.adapter.web.permission;

import com.tiny.platform.identityaccess.application.service.WorkflowAccessSnapshots;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Complete authorized input snapshots; final workflow mutation rechecks all native facts. */
@RestController
public final class WorkflowAccessSnapshotController {
    private final WorkflowAccessSnapshots snapshots;
    public WorkflowAccessSnapshotController(WorkflowAccessSnapshots snapshots){this.snapshots=snapshots;}
    @GetMapping("/sys/roles/{id}/workflow-snapshot")
    public ResponseEntity<Map<String,Object>> role(@PathVariable("id")long id){return ResponseEntity.ok().header("Cache-Control","no-store").body(snapshots.role(id));}
    @GetMapping("/sys/permissions/{id}/workflow-snapshot")
    public ResponseEntity<Map<String,Object>> permission(@PathVariable("id")long id){return ResponseEntity.ok().header("Cache-Control","no-store").body(snapshots.permission(id));}
}
