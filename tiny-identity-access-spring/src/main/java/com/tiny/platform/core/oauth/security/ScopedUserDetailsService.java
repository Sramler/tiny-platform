package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import org.springframework.security.core.userdetails.UserDetailsService;

/** Reload an identified user in the active scope after the original credential was verified. */
public interface ScopedUserDetailsService extends UserDetailsService {
    SecurityUser loadUserById(long userId);
}
