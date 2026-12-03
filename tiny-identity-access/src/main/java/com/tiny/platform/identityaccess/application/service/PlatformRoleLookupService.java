package com.tiny.platform.identityaccess.application.service;

import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto;
import java.util.List;

/** Published application query contract for platform-role selectors. */
public interface PlatformRoleLookupService {

    List<PlatformRoleOptionDto> findOptions(String keyword, int limit);

    /** Visible platform roles with a persisted direct source for the target, including expired sources. */
    List<PlatformRoleOptionDto> findAssignedOptions(long targetUserId, String keyword, long afterRoleId, int limit);
}
