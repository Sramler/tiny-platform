package com.tiny.platform.identityaccess.application.service;

import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import java.util.List;
import java.util.Optional;

/** Authorized scalar projections; role membership and permission bindings are separate operations. */
public interface RoleQueries {
    record Page(List<RoleResponseDto> records,long total) { public Page { records=List.copyOf(records); } }
    Page list(RoleRequestDto query,int page,int size);
    Optional<RoleResponseDto> detail(long id);
    List<RoleResponseDto> options();
}
