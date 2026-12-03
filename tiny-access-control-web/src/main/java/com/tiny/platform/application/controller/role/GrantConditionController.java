package com.tiny.platform.application.controller.role;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand;
import com.tiny.platform.identityaccess.application.service.GrantConditionCommands;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/sys/roles/{roleId}/permission-grants")
public final class GrantConditionController {
    private final GrantConditionCommands commands;
    public GrantConditionController(GrantConditionCommands commands){this.commands=commands;}
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> invalidCommand(IllegalArgumentException error) {
        var problem=ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"授权条件或授予上限配置无效，请检查目标业务操作、范围和修订号");
        problem.setProperty("code","INVALID_GRANT_CONFIGURATION");
        return ResponseEntity.badRequest().header("Cache-Control","no-store").body(problem);
    }
    @PutMapping public ResponseEntity<GrantConditionCommands.BatchResult> writeBatch(@PathVariable long roleId,@RequestBody Map<String,Object> payload) {
        return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.writeBatch(roleId,GrantConditionBatchCommand.from(payload)));
    }
    @GetMapping("/{permissionId}") public ResponseEntity<GrantConditionCommands.View> read(@PathVariable long roleId,@PathVariable long permissionId) {
        return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.read(roleId,permissionId));
    }
    @PutMapping("/{permissionId}") public ResponseEntity<GrantConditionCommands.View> write(@PathVariable long roleId,@PathVariable long permissionId,@RequestBody Map<String,Object> payload) {
        return ResponseEntity.ok().header("Cache-Control","no-store").body(commands.write(roleId,permissionId,GrantConditionCommand.from(payload)));
    }
}
