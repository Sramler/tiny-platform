package com.tiny.platform.accesscontrol.domain.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.PlatformConstraint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import java.util.List;
import java.util.Set;

/** Complete release document. Platform constraints cannot be replaced by a tenant-only fragment. */
public record PolicyRelease(long epoch, List<Policy> policies, List<PlatformConstraint> platformConstraints, ConfigurationChanges configurationChanges) {
    public PolicyRelease(long epoch, List<Policy> policies, List<PlatformConstraint> platformConstraints) {
        this(epoch, policies, platformConstraints, null);
    }
    public PolicyRelease {
        if (epoch < 1) { throw new IllegalArgumentException("Release epoch must be positive"); }
        policies = List.copyOf(policies);
        platformConstraints = List.copyOf(platformConstraints);
        if (policies.size() + platformConstraints.size() > 10000) {
            throw new IllegalArgumentException("Release exceeds policy count budget");
        }
    }

    /** Candidate preview is distinct from execution: published release consumption uses current database configuration. */
    public PolicyBundle compileCandidate(OperationRegistry registry, Set<String> executableObligations) {
        return new PolicyBundle(epoch, policies, configurationChanges == null ? registry : configurationChanges.candidateRegistry(registry), executableObligations, platformConstraints);
    }

    public PolicyBundle compile(OperationRegistry registry, Set<String> executableObligations) {
        return new PolicyBundle(epoch, policies, registry, executableObligations, platformConstraints);
    }
}
