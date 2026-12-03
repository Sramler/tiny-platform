package com.tiny.platform.core.oauth.service;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import java.util.Map;
/** Authentication challenge presentation only. Enrollment and credential mutation are separate native PBAC commands. */
public interface SecurityService { Map<String,Object> getSecurityStatus(User user); }
