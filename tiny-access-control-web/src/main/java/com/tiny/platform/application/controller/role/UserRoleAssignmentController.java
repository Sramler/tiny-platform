package com.tiny.platform.application.controller.role;
import com.tiny.platform.identityaccess.application.service.UserRoleAssignments;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.*;
@RestController
@RequestMapping("/sys/users/{id}")
public class UserRoleAssignmentController {
    private final UserRoleAssignments assignments;
    public UserRoleAssignmentController(UserRoleAssignments assignments){this.assignments=Objects.requireNonNull(assignments);}
    @GetMapping("/role-assignments")
    public List<UserRoleAssignments.Assignment> assignments(@PathVariable long id,@RequestParam Map<String,String> parameters) {
        if(!parameters.isEmpty())throw BusinessException.validationError("Role assignment query accepts no scope override");
        return assignments.visibleAssignments(id);
    }
    @GetMapping("/role-candidates")
    public List<UserRoleAssignments.Candidate> candidates(@PathVariable long id,@RequestParam(required=false)String roleCode,@RequestParam(defaultValue="100")int limit,@RequestParam Map<String,String> parameters) {
        if(!Set.of("roleCode","limit").containsAll(parameters.keySet())||limit<1||limit>100)throw BusinessException.validationError("Invalid role candidate query");
        return assignments.candidates(id,roleCode,limit);
    }
    @PatchMapping("/role-assignments")
    public ResponseEntity<Void> change(@PathVariable long id,@RequestBody UserRoleChangeRequest request) {
        assignments.change(id,request.toDelta());return ResponseEntity.noContent().build();
    }
}
