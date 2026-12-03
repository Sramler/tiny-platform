package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.*;
/** Server-side PIP only. Implementations validate original admission proof/current material in the caller's owned transaction. */
public interface TrustedRiskFactsPort {
 record SubjectBinding(String subjectId,PolicyModel.Scope scope) {
  public SubjectBinding{Objects.requireNonNull(subjectId);Objects.requireNonNull(scope);if(!subjectId.matches("[1-9][0-9]*|workload:[a-z][a-z0-9-]{0,63}"))throw new IllegalArgumentException("Stable subject required");}
 }
 record Capture(SubjectBinding subject,String providerId,String evidenceVersion,String originalProofDigest,
                Instant observedAt,Instant validUntil,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Map<PolicyModel.Attribute,Instant> futureTransitions) {
  public Capture{
   Objects.requireNonNull(subject);Objects.requireNonNull(observedAt);Objects.requireNonNull(validUntil);facts=Map.copyOf(facts);futureTransitions=Map.copyOf(futureTransitions);
   if(!validUntil.isAfter(observedAt)||!"native-original-authentication".equals(providerId)
    ||!evidenceVersion.matches("[0-9a-f]{64}")||!originalProofDigest.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Trusted bounded native risk evidence required");
   if(futureTransitions.entrySet().stream().anyMatch(e->!TrustedRiskAttributes.TYPES.containsKey(e.getKey())||!e.getValue().isAfter(observedAt)))throw new IllegalArgumentException("Only future transitions of captured facts may bound a phase");
   if(facts.keySet().stream().anyMatch(a->!TrustedRiskAttributes.TYPES.containsKey(a)))throw new IllegalArgumentException("Registered native risk facts required");
  }
  public Instant deadlineFor(Set<PolicyModel.Attribute> dependencies){Instant result=validUntil;for(var attribute:dependencies){var transition=futureTransitions.get(attribute);if(transition!=null&&transition.isBefore(result))result=transition;}return result;}
  public void requireFresh(SubjectBinding requested,Instant now){if(!subject.equals(requested)||now.isBefore(observedAt)||!now.isBefore(validUntil))throw new IllegalStateException("Risk evidence expired or subject/scope changed");}
 }
 default Instant verifyOperation(PolicyModel.Request request,Instant until){return until;}
 boolean supports(SubjectBinding subject);
 Capture capture(SubjectBinding subject);
 void guardPhase(Capture capture,Instant validUntil);
}
