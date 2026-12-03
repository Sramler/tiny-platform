package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.*;
/** Explicit application acquisition before the official pure PDP. Callers retain their current source/epoch fences. */
public final class TrustedRiskDecisions {
 private TrustedRiskDecisions(){}
 public static PolicyModel.Decision evaluate(PolicyModel.Request request,List<PolicyModel.Grant> grants,List<PolicyModel.Policy> policies,List<PolicyModel.PlatformConstraint> constraints,Set<String> obligations,Instant until){
  var risk=TrustedRiskFactsPip.enrich(request,Objects.requireNonNull(until),TrustedRiskDependencies.applicable(request,grants,policies,constraints));
  var decision=new com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint().evaluate(risk.request(),grants,policies,constraints,obligations);
  return decision;
 }
 public static List<PolicyModel.Decision> evaluateBatch(List<PolicyModel.Request> requests,List<PolicyModel.Grant> grants,List<PolicyModel.Policy> policies,List<PolicyModel.PlatformConstraint> constraints,Set<String> obligations,Instant until){
  return requests.stream().map(request->evaluate(request,grants,policies,constraints,obligations,until)).toList();
 }
}
