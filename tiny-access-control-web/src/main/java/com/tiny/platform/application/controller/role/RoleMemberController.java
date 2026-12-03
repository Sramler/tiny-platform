package com.tiny.platform.application.controller.role;

import com.tiny.platform.identityaccess.application.service.RoleMemberQueries;
import com.tiny.platform.identityaccess.application.service.RoleMemberChanges;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.*;

@RestController
@RequestMapping("/sys/roles/{id}")
public class RoleMemberController {
    private final RoleMemberQueries queries;
    private final RoleMemberChanges changes;
    public RoleMemberController(RoleMemberQueries queries,RoleMemberChanges changes){this.queries=Objects.requireNonNull(queries);this.changes=Objects.requireNonNull(changes);}
    @GetMapping("/members")
    public List<RoleMemberQueries.Member> members(@PathVariable long id,@RequestParam Map<String,String> parameters) {
        if(!parameters.isEmpty())throw BusinessException.validationError("成员查询不接受旧作用域参数");
        return queries.visibleMembers(id);
    }
    @GetMapping("/member-candidates")
    public List<RoleMemberQueries.Candidate> candidates(@PathVariable long id,@RequestParam(required=false)String username,
            @RequestParam(defaultValue="100")int limit,@RequestParam Map<String,String> parameters) {
        if(parameters.keySet().stream().anyMatch(key->!Set.of("username","limit").contains(key)))throw BusinessException.validationError("未知的成员候选查询参数");
        return queries.candidates(id,username,limit);
    }
    @PatchMapping("/members")
    public ResponseEntity<Void> change(@PathVariable long id,@RequestBody RoleMemberChangeRequest request) {
        changes.change(id,request.toDelta());return ResponseEntity.noContent().build();
    }
}
