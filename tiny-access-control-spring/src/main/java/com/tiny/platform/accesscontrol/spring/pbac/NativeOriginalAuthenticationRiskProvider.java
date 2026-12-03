package com.tiny.platform.accesscontrol.spring.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.*;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
/** Current server-held proof only. No device/client facts and no manufactured verification timestamp. */
public final class NativeOriginalAuthenticationRiskProvider implements TrustedRiskFactsPort {
 private OperationVerification.Gate operationGate=(request,until)->until;
 public NativeOriginalAuthenticationRiskProvider withOperationVerification(OperationVerification.Gate gate){this.operationGate=Objects.requireNonNull(gate);return this;}
 public Instant verifyOperation(PolicyModel.Request request,Instant until){return operationGate.check(request,until);}
 private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final OriginalCredentialTransactionFence originalFence;private final Clock clock;
 public NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,OriginalCredentialTransactionFence originalFence,Clock clock){this.freshness=Objects.requireNonNull(freshness);this.originalFence=Objects.requireNonNull(originalFence);this.clock=Objects.requireNonNull(clock);}
 public boolean supports(SubjectBinding subject){
  var original=VerifiedCredentialContext.current();
  return original!=null&&subject.subjectId().equals(Long.toString(original.subjectId()))
   &&subject.scope().kind().name().equals(original.scopeType())
   &&subject.scope().id().equals(original.scopeId()==null?"platform":Long.toString(original.scopeId()));
 }
 public Capture capture(SubjectBinding requested){
  var admitted=VerifiedCredentialContext.current();var now=clock.instant();
  if(admitted==null||!requested.subjectId().equals(Long.toString(admitted.subjectId()))||!requested.scope().kind().name().equals(admitted.scopeType())||!requested.scope().id().equals(admitted.scopeId()==null?"platform":Long.toString(admitted.scopeId())))throw new VerifiedCredentialContext.Rejected("Exact original risk admission required");
  originalFence.lockOriginal(admitted);
  Instant base=admitted.authorityUntil();
  if(admitted.kind()==VerifiedCredentialContext.Kind.REQUEST&&admitted.authenticationUntil().isBefore(base))base=admitted.authenticationUntil();
  if(!now.isBefore(base))throw new VerifiedCredentialContext.Rejected("Original risk authority expired");
  var proof=admitted.originalFactors().stream().filter(f->Set.of("FACTOR_PASSWORD","FACTOR_OAUTH2").contains(f.factorAuthority())).max(Comparator.comparing(CredentialRealmProof::verifiedAt));
  var totp=admitted.originalFactors().stream().filter(f->"FACTOR_TOTP".equals(f.factorAuthority())).max(Comparator.comparing(CredentialRealmProof::verifiedAt));
  var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();var transitions=new HashMap<PolicyModel.Attribute,Instant>();
  facts.put(TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text(state(proof,now,freshness.authentication(),TrustedRiskAttributes.AUTHENTICATION,transitions)));
  facts.put(TrustedRiskAttributes.TOTP,new PolicyModel.Text(state(totp,now,freshness.sensitiveTotp(),TrustedRiskAttributes.TOTP,transitions)));
  proof.ifPresent(f->{facts.put(TrustedRiskAttributes.ORIGINAL_VERIFICATION,new PolicyModel.IntegerValue(f.verifiedAt().getEpochSecond()));facts.put(TrustedRiskAttributes.REALM,new PolicyModel.Text(f.realm().key()));});
  String factors=admitted.originalFactors().stream().map(Object::toString).sorted().reduce("",(a,b)->a+"\n"+b);
  String digest=sha(admitted.subjectId()+"|"+admitted.scopeType()+"|"+admitted.scopeId()+"|"+admitted.tokenSecurityVersion()+"|"+admitted.tokenNotBefore()+"|"+admitted.authenticationUntil()+"|"+admitted.authorityUntil()+"|"+admitted.kind()+factors);
  return new Capture(requested,"native-original-authentication",digest,digest,now,base,facts,transitions);
 }
 public void guardPhase(Capture capture,Instant until){capture.requireFresh(capture.subject(),clock.instant());if(until.isAfter(capture.validUntil()))throw new IllegalArgumentException("Phase cannot extend original authority");originalFence.guardUntil(capture.observedAt(),until);}
 private static String state(Optional<CredentialRealmProof> proof,Instant now,Duration age,PolicyModel.Attribute attribute,Map<PolicyModel.Attribute,Instant> transitions){
  var evidence=com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluateVerifiedAt(proof.map(CredentialRealmProof::verifiedAt).orElse(null),now,age);
  if(evidence.state()==com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.RECENT)transitions.put(attribute,evidence.validUntil());
  return evidence.state().name();
 }
 private static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
