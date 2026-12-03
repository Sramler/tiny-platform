package com.tiny.platform.core.oauth.config;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort;
import java.time.Instant;
/** Auth-protocol fixtures have no business risk source; risk-dependent business policy remains UNKNOWN. */
final class AuthenticationOnlyRiskFixture {
 static TrustedRiskFactsPort unavailable(){return new TrustedRiskFactsPort(){
  public boolean supports(SubjectBinding subject){return false;}
  public Capture capture(SubjectBinding subject){throw new AssertionError("Authentication-only fixture must not manufacture risk evidence");}
  public void guardPhase(Capture capture,Instant until){throw new AssertionError("No fixture risk phase was captured");}
 };}
}
