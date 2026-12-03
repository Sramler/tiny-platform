package com.tiny.platform.application.controller.role;

import com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase;
import com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase.Snapshot;
import org.springframework.web.bind.annotation.*;
import java.util.ConcurrentModificationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

@RestController
@RequestMapping("/sys/roles/{id}/navigation-grants")
public final class RoleNavigationGrantController {
    private final RoleNavigationGrantUseCase grants;
    public RoleNavigationGrantController(RoleNavigationGrantUseCase grants) { this.grants=grants; }
    @GetMapping public Snapshot read(@PathVariable("id") long roleId) { return grants.read(roleId); }
    @PutMapping public Snapshot change(@PathVariable("id") long roleId,@RequestBody RoleNavigationGrantUseCase.Command command) {
        return grants.change(roleId,command);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidSelection(IllegalArgumentException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,error.getMessage());
    }

    @ExceptionHandler(ConcurrentModificationException.class)
    public ProblemDetail staleSelection(ConcurrentModificationException error) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.getMessage());
        problem.setProperty("code", "ROLE_AUTHORIZATION_VERSION_CONFLICT");
        return problem;
    }
}
