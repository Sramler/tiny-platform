package com.tiny.platform.accesscontrol.application.service;

import com.tiny.platform.accesscontrol.application.dto.PermissionOptionDto;
import java.util.List;

/** Published application query contract for permission selectors. */
public interface PermissionLookupService {

    List<PermissionOptionDto> findPermissionOptions(String keyword, int limit);
}
