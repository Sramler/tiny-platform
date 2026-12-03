package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.infrastructure.auth.user.domain.User;
import java.util.Optional;

/** Internal exact-scope account resolution. Identity/profile/credential mutations use native command ports. */
public interface UserService {
    Optional<User> findByUsername(String username);
}
