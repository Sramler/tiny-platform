package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Trusted PIP output; business adapters depend on this application contract, not JDBC storage. */
public record AuthorizationFacts(String resourceId, Request request, List<Grant> grants, Instant validUntil) {
    public AuthorizationFacts {
        if (resourceId == null || resourceId.isBlank() || !resourceId.equals(resourceId.trim())) {
            throw new IllegalArgumentException("Canonical resourceId required");
        }
        Objects.requireNonNull(request, "request");
        grants = List.copyOf(grants);
        Objects.requireNonNull(validUntil, "validUntil");
    }
}
