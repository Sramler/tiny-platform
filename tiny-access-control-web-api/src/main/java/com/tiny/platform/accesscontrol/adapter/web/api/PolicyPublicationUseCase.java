package com.tiny.platform.accesscontrol.adapter.web.api;

import java.util.List;
import java.util.Set;

/** Access-owned publication boundary. Implementations retain transactional authorization and original evidence checks. */
public interface PolicyPublicationUseCase {
    Proposal propose(long expectedEpoch, String document);
    ProposalPage list(int page, int size);
    Proposal detail(String id);
    void approve(String id, String reviewedDigest);

    public record Proposal(String id, @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) long baseEpoch,
                           String digest, @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) long proposedBy, String status,
                           String createdAt, String expiresAt, String document,
                           @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long approvedEpoch,
                           Set<String> allowedActions,
                           @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) long policyEpoch) {
        public Proposal { allowedActions = Set.copyOf(allowedActions); }
        public Proposal project(Set<String> actions, long epoch) {
            return new Proposal(id, baseEpoch, digest, proposedBy, status, createdAt, expiresAt, document, approvedEpoch, actions, epoch);
        }
    }
    public record ProposalPage(List<Proposal> items, int page, int size, Set<String> allowedActions,
                               @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) long policyEpoch, String configurationDocument) {
        public ProposalPage(List<Proposal> items,int page,int size,Set<String> allowedActions,long policyEpoch){this(items,page,size,allowedActions,policyEpoch,null);}
        public ProposalPage { items = List.copyOf(items); allowedActions = Set.copyOf(allowedActions); }
    }
    final class PublicationConflict extends RuntimeException {
        public PublicationConflict(Throwable cause) { super("Policy publication version changed", cause); }
    }
}
