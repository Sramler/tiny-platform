package com.tiny.platform.accesscontrol.domain.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
/** Pure code-owned capability declaration. External device/session provider attributes are deliberately unregistered. */
public final class TrustedRiskAttributes {
 private TrustedRiskAttributes(){}
 public static final PolicyModel.Attribute AUTHENTICATION=attr("trustedAuthenticationState"),TOTP=attr("trustedTotpRecency"),ORIGINAL_VERIFICATION=attr("trustedOriginalVerificationEpochSecond"),REALM=attr("trustedCredentialRealm");
 public static final Map<PolicyModel.Attribute,AttributeSchema.Type> TYPES=Map.of(AUTHENTICATION,AttributeSchema.Type.TEXT,TOTP,AttributeSchema.Type.TEXT,ORIGINAL_VERIFICATION,AttributeSchema.Type.INTEGER,REALM,AttributeSchema.Type.TEXT);
 private static PolicyModel.Attribute attr(String name){return new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,name);}
}
