package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Trusted query inputs handed to the repository only inside the owning PEP callback. */
public record QueryAuthorization(PbacExecutionService.Invocation invocation, Request request, List<Grant> grants, PolicyRelease release, Instant validUntil) {
    public QueryAuthorization {
        Objects.requireNonNull(invocation); Objects.requireNonNull(request); grants = List.copyOf(grants); Objects.requireNonNull(release);
        if (!request.now().isBefore(Objects.requireNonNull(validUntil))) {
            throw new IllegalArgumentException("Query snapshot must be fresh");
        }
    }
}
