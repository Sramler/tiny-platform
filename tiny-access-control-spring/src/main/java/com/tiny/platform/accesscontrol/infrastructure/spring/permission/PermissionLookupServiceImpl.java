package com.tiny.platform.accesscontrol.infrastructure.spring.permission;

import com.tiny.platform.accesscontrol.application.service.*;
import com.tiny.platform.accesscontrol.application.dto.PermissionOptionDto;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class PermissionLookupServiceImpl implements PermissionLookupService {
    private final PermissionQueries queries;
    public PermissionLookupServiceImpl(PermissionQueries queries){this.queries=java.util.Objects.requireNonNull(queries);}
    @Override public List<PermissionOptionDto> findPermissionOptions(String keyword,int limit){return queries.options(keyword,limit);}
}
