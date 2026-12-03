package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.Optional;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only internal resolution; no shared identity, password or role writer remains. */
@Service
public class UserServiceImpl implements UserService {
    private final AuthUserResolutionService users;
    public UserServiceImpl(AuthUserResolutionService users){this.users=Objects.requireNonNull(users);}
    @Override @Transactional(readOnly=true)
    public Optional<User> findByUsername(String username){
        String scope=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId();Long id=TenantContext.getActiveScopeId();
        if("PLATFORM".equals(scope)&&tenant==null&&id==null)return users.resolveUserRecordInPlatform(username);
        if("TENANT".equals(scope)&&tenant!=null&&tenant>0&&tenant.equals(id))return users.resolveUserRecordInActiveTenant(username,tenant);
        throw new IllegalStateException("Exact native active scope required for account resolution");
    }
}
