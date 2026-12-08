package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoleAssignmentEffectsTest {
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:user:read";
    private SourceAuthorization proof(Condition condition){return new SourceAuthorization("proof",SCOPE,ACTION,"user",List.of(new Policy("legacy",SCOPE,ACTION,"user",Effect.ALLOW,condition,Set.of())));}
    private Status status(Condition source,SourceAuthorization proof){return RoleAssignmentEffects.classify(8,source,proof,List.of(),List.of());}
    private Report report(Status... statuses){var entries=new ArrayList<Entry>();for(var s:statuses)entries.add(new Entry(8,1,entries.size()+1,ACTION,"user",s));return new Report("a".repeat(64),8,SCOPE,List.of(1L),14,entries,entries.stream().anyMatch(e->e.status()==Status.AVAILABLE||e.status()==Status.CONDITIONAL));}
    @Test void historicalSubjectDoesNotExpandToNewRecipient(){assertEquals(Status.SUBJECT_EXCLUDED,status(new Constant(true),proof(new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("7")))));}
    @Test void objectConditionRemainsConditional(){assertEquals(Status.CONDITIONAL,status(new Constant(true),proof(new Equal(new Attribute(Namespace.RESOURCE,"owner"),new Text("8")))));}
    @Test void missingProofDoesNotBecomeAvailable(){assertEquals(Status.UNACTIVATED,status(new Constant(true),null));}
    @Test void denialAndUnknownDenialArePreserved(){var p=proof(new Constant(true));assertEquals(Status.DENIED,RoleAssignmentEffects.classify(8,new Constant(true),p,List.of(new Policy("deny",SCOPE,ACTION,"user",Effect.DENY,new Constant(true),Set.of())),List.of()));assertEquals(Status.CONDITIONAL,RoleAssignmentEffects.classify(8,new Constant(true),p,List.of(),List.of(new PlatformConstraint("constraint",ACTION,"user",new Equal(new Attribute(Namespace.RESOURCE,"blocked"),new Flag(true))))));}
    @Test void blockedAndEmptyReportsCannotBeAcknowledged(){for(var r:List.of(report(),report(Status.SUBJECT_EXCLUDED),report(Status.UNACTIVATED,Status.DENIED)))assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(r,"a".repeat(64)));}
    @Test void partialRequiresExactDigestAndManualConfirmation(){var r=report(Status.AVAILABLE,Status.SUBJECT_EXCLUDED);assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(r,null));assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(r,"old"));assertDoesNotThrow(()->RoleAssignmentEffects.requireConfirmed(r,"a".repeat(64)));}
    @Test void conditionalRequiresReviewButAllAvailableDoesNot(){assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report(Status.CONDITIONAL),null));assertDoesNotThrow(()->RoleAssignmentEffects.requireConfirmed(report(Status.AVAILABLE),null));assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report(Status.AVAILABLE),"stale"));}
    @Test void boundedConfirmationSetAcceptsOnlyExactDigest(){var r=report(Status.CONDITIONAL);assertDoesNotThrow(()->RoleAssignmentEffects.requireConfirmed(r,"b".repeat(64)+","+"a".repeat(64)));for(String value:List.of("bad", "b".repeat(64),"a".repeat(64)+",",String.join(",",Collections.nCopies(51,"a".repeat(64)))))assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(r,value));}

    @Test void platformConstraintTrueDeniesFalseDoesNot(){var p=proof(new Constant(true));assertEquals(Status.DENIED,RoleAssignmentEffects.classify(8,new Constant(true),p,List.of(),List.of(new PlatformConstraint("blocked",ACTION,"user",new Constant(true)))));assertEquals(Status.AVAILABLE,RoleAssignmentEffects.classify(8,new Constant(true),p,List.of(),List.of(new PlatformConstraint("not-blocked",ACTION,"user",new Constant(false)))));}
    @Test void historicalObligationCannotBeAdvertisedAsUnconditional(){var p=new SourceAuthorization("proof",SCOPE,ACTION,"user",List.of(new Policy("with-obligation",SCOPE,ACTION,"user",Effect.ALLOW,new Constant(true),Set.of("step-up"))));assertEquals(Status.CONDITIONAL,status(new Constant(true),p));}

    @Test void unregisteredOperationCannotBeConfirmedAsUsable(){var report=report(Status.UNREGISTERED);assertFalse(report.canConfirm());assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report,"a".repeat(64)));}

    @Test void invalidSourceCannotBeConfirmedAsUsable(){var report=report(Status.INVALID_SOURCE);assertFalse(report.canConfirm());assertThrows(ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report,"a".repeat(64)));}

    @Test
    void verifiedWorkflowCandidateCanBeConfirmedWithoutBusinessPermissions() {
        String digest = "a".repeat(64);
        var review = new Report(digest, 8, SCOPE, List.of(1L), 14, List.of(), true, null,
            List.of(new WorkflowCandidate(1, "document_review", "document_review:1:verified")));
        assertThrows(ReviewRequired.class, () -> RoleAssignmentEffects.requireConfirmed(review, null));
        assertThrows(ReviewRequired.class, () -> RoleAssignmentEffects.requireConfirmed(review, "b".repeat(64)));
        assertDoesNotThrow(() -> RoleAssignmentEffects.requireConfirmed(review, digest));
    }

}
