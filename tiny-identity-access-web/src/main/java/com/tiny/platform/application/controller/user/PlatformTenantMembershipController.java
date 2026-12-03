package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations;
import java.util.Map;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/platform/tenants/{tenantId}/memberships")
public final class PlatformTenantMembershipController {
    private final JdbcTenantMembershipOperations memberships;

    public PlatformTenantMembershipController(JdbcTenantMembershipOperations memberships) {
        this.memberships = memberships;
    }

    @PostMapping("/join")
    public ResponseEntity<JdbcTenantMembershipOperations.View> join(
            @PathVariable String tenantId, @RequestBody Map<String,Object> body) {
        if (body == null || !body.keySet().equals(Set.of("userId")) || !(body.get("userId") instanceof String userId)) {
            throw new InvalidMembershipCommand();
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(memberships.platformJoin(id(tenantId), id(userId)));
    }

    @PostMapping("/{membershipId}/remove")
    public ResponseEntity<JdbcTenantMembershipOperations.View> remove(
            @PathVariable String tenantId, @PathVariable String membershipId, @RequestBody Map<String,Object> body) {
        if (body == null || !body.keySet().equals(Set.of("expectedRevision"))
                || !(body.get("expectedRevision") instanceof String revision)) {
            throw new InvalidMembershipCommand();
        }
        JdbcTenantMembershipOperations.Selection selection;
        try {
            selection = new JdbcTenantMembershipOperations.Selection(membershipId, revision);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidMembershipCommand();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memberships.platformRemove(id(tenantId), selection));
    }

    private static long id(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) throw new InvalidMembershipCommand();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw new InvalidMembershipCommand();
        }
    }

    private static final class InvalidMembershipCommand extends RuntimeException {}

    @ExceptionHandler(InvalidMembershipCommand.class)
    public ResponseEntity<Map<String,String>> invalidCommand() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(Map.of("error", "invalid_platform_membership_command"));
    }
}
