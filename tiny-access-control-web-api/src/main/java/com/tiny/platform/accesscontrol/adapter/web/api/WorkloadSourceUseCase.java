package com.tiny.platform.accesscontrol.adapter.web.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Explicit independent workload-source governance; no runtime credential is accepted from a browser. */
public interface WorkloadSourceUseCase {
    record Grant(String scopeType,Long scopeId,String action,String resourceType,String conditionDocument) {}
    record Propose(String principalId,long expectedHeadRevision,Instant startsAt,Instant endsAt,List<Grant> grants,boolean untilRevoked) {
        public Propose(String principalId,long expectedHeadRevision,Instant startsAt,Instant endsAt,List<Grant> grants) {
            this(principalId,expectedHeadRevision,startsAt,endsAt,grants,false);
        }
        public Propose { grants=List.copyOf(grants); }
    }
    record Approve(String definitionSha256,long expectedHeadRevision) {}
    record Revoke(String sourceId,long generation,long expectedRevision,String reason) {}
    record Proposal(String proposalId,String sourceId,String principalId,long expectedHeadRevision,long policyEpoch,
                    long proposerId,String definitionSha256,Instant expiresAt,String status,List<Grant> grants,Instant startsAt,Instant endsAt,Set<String> allowedActions) {}
    record Receipt(String receiptId,String sourceId,String principalId,long generation,String definitionSha256,Instant recordedAt) {}
    record CurrentSource(String sourceId,long generation,long revision,String status,Instant startsAt,Instant endsAt) {}
    record Candidate(String principalId,long headRevision,CurrentSource currentSource,Set<String> allowedActions,Set<String> conditionalActions) {}
    record Attribute(String namespace,String name,String type) {}
    record Action(String action,String resourceType,List<Attribute> attributes) {}
    record Catalogue(List<Candidate> items,List<Action> actions) {}
    /** Prospective scope for principals without a source; never substitutes for a stored source's targets. */
    record CatalogueScope(String targetScopeType,Long targetScopeId) {
        public CatalogueScope {
            if (!("PLATFORM".equals(targetScopeType) && targetScopeId == null)
                    && !("TENANT".equals(targetScopeType) && targetScopeId != null && targetScopeId > 0))
                throw new IllegalArgumentException("Explicit canonical catalogue target scope required");
        }
    }
    List<Proposal> list();
    Catalogue workloads(CatalogueScope scope);
    Proposal propose(Propose command);
    Proposal detail(String proposalId);
    Receipt approve(String proposalId,Approve command);
    Receipt revoke(Revoke command);
}
