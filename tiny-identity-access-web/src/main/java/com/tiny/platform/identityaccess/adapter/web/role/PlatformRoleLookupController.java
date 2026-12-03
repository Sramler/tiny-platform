package com.tiny.platform.identityaccess.adapter.web.role;

import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto;
import com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/platform/roles")
public class PlatformRoleLookupController {

    private final PlatformRoleLookupService platformRoleLookupService;
    private final com.tiny.platform.infrastructure.auth.role.service.PlatformRoleApplicationCandidates candidates;

    public PlatformRoleLookupController(PlatformRoleLookupService platformRoleLookupService, com.tiny.platform.infrastructure.auth.role.service.PlatformRoleApplicationCandidates candidates) {
        this.platformRoleLookupService = platformRoleLookupService;
        this.candidates = candidates;
    }

    @GetMapping("/options")
    public ResponseEntity<List<PlatformRoleOptionDto>> getOptions(
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "limit", required = false, defaultValue = "200") Integer limit,
        @RequestParam(value = "targetUserId", required = false) Long targetUserId,
        @RequestParam(value = "actionType", required = false) String actionType
    ) {
        if (targetUserId != null || actionType != null) return ResponseEntity.ok(candidates.find(targetUserId,actionType,keyword,limit == null ? 200 : limit));
        return ResponseEntity.ok(platformRoleLookupService.findOptions(keyword, limit == null ? 200 : limit));
    }
}
