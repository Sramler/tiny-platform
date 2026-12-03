package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.*;import java.util.*;
/** Isolated contract probe, not a replacement for real original-credential SQL/HTTP acceptance. */
public final class TrustedRiskPipContractProbe {
 public static void main(String[] args){
  var now=Instant.parse("2026-10-09T00:00:00Z");var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21");var subject=new TrustedRiskFactsPort.SubjectBinding("7",scope);
  var request=new PolicyModel.Request("7",scope,scope,"risk:test:read","test",true,Map.of(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")),now);
  var transition=now.plusSeconds(10);var originalUntil=now.plusSeconds(3600);int[] captures={0},guards={0};
  TrustedRiskFactsPort port=new TrustedRiskFactsPort(){public boolean supports(SubjectBinding s){return s.subjectId().matches("[1-9][0-9]*");}public Capture capture(SubjectBinding s){captures[0]++;return new Capture(subject,"native-original-authentication","a".repeat(64),"b".repeat(64),now,originalUntil,Map.of(TrustedRiskAttributes.TOTP,new PolicyModel.Text("EXPIRED"),TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text("RECENT")),Map.of(TrustedRiskAttributes.AUTHENTICATION,transition));}public void guardPhase(Capture c,Instant until){guards[0]++;}};
  var missing=TrustedRiskFactsPip.enrich(request,originalUntil,Set.of(TrustedRiskAttributes.TOTP));
  check(!missing.request().facts().containsKey(TrustedRiskAttributes.TOTP),"client fact stripped");
  check(new PolicyModel.Not(new PolicyModel.Equal(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT"))).evaluate(missing.request().facts())==PolicyModel.Match.UNKNOWN,"missing under NOT UNKNOWN");
  try(var ignored=TrustedRiskFactsPip.bind(port)){
   var ordinary=TrustedRiskFactsPip.enrich(request,originalUntil,Set.of());check(captures[0]==0&&ordinary.validUntil().equals(originalUntil),"unrelated operation no provider/no clamp");
   var expired=TrustedRiskFactsPip.enrich(request,originalUntil,Set.of(TrustedRiskAttributes.TOTP));check(expired.validUntil().equals(originalUntil),"EXPIRED optional recency no past clamp");check(expired.request().facts().get(TrustedRiskAttributes.TOTP).equals(new PolicyModel.Text("EXPIRED")),"trusted overwrite");
   var recent=TrustedRiskFactsPip.enrich(request,originalUntil,Set.of(TrustedRiskAttributes.AUTHENTICATION));check(recent.validUntil().equals(transition),"referenced future transition clamps phase");
  }
  check(captures[0]==2&&guards[0]==2,"current reevaluation every phase");
  check(TrustedRiskDependencies.referenced(List.of(new PolicyModel.Not(new PolicyModel.Equal(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT"))))).equals(Set.of(TrustedRiskAttributes.TOTP)),"official nested AST dependencies");
  System.out.println("CONTRACT PASS: client stripping; missing/NOT UNKNOWN; unrelated no clamp; expired recency no past clamp; current future transition; reevaluation; nested dependencies. No SQL/HTTP claim.");
 }
 private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
}
