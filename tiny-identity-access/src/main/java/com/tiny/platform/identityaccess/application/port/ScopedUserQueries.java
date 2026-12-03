package com.tiny.platform.identityaccess.application.port;

import com.tiny.platform.identityaccess.application.model.ScopedUserSummary;
import java.util.Optional;

/** Exact current-scope single-object read; independent current native authorization. */
public interface ScopedUserQueries {
    Optional<ScopedUserSummary> get(long userId);
}
