package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;

/** A strict scalar JSON attribute avoids OAuth/Session polymorphic-type restoration of untrusted historical shapes. */
public final class OriginalAuthenticationGrantCodec {
    public static final String ATTRIBUTE="tiny.originalAuthenticationGrant.v1";
    private static final ObjectMapper MAPPER=new ObjectMapper();
    private OriginalAuthenticationGrantCodec(){}
    public static String encode(OriginalAuthenticationGrant grant){
        var s=grant.originalAuthentication();var value=new LinkedHashMap<String,Object>();value.put("schema",1);value.put("authorizationId",grant.authorizationId());value.put("subjectId",Long.toString(s.subjectId()));value.put("scopeType",s.scopeType());value.put("tenantId",id(s.tenantId()));value.put("scopeId",id(s.scopeId()));value.put("tokenSecurityVersion",s.tokenSecurityVersion());value.put("tokenNotBefore",s.tokenNotBefore().toString());value.put("authenticationUntil",s.authenticationUntil().toString());value.put("authorityUntil",s.authorityUntil().toString());value.put("firstRefreshIssuedAt",time(grant.firstRefreshIssuedAt()));value.put("refreshGrantUntil",time(grant.originalRefreshGrantUntil()));
        value.put("factors",s.originalFactors().stream().map(proof->{var factor=new LinkedHashMap<String,Object>();factor.put("authority",proof.factorAuthority());factor.put("verifiedAt",proof.verifiedAt().toString());factor.put("credentialId",Long.toString(proof.credentialId()));factor.put("credentialGeneration",Long.toString(proof.credentialGeneration()));factor.put("realmKey",proof.realm().key());factor.put("verificationOrigin",VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()));return factor;}).toList());return MAPPER.writeValueAsString(value);
    }
    public static OriginalAuthenticationGrant decode(Object attribute,Instant now){
        try{return decodeDocument(attribute,now);}catch(IllegalArgumentException|tools.jackson.core.JacksonException malformed){throw rejected();}
    }
    private static OriginalAuthenticationGrant decodeDocument(Object attribute,Instant now){
        if(!(attribute instanceof String document)||document.length()>65536)throw rejected();var value=MAPPER.readValue(document,new TypeReference<Map<String,Object>>(){});
        if(!value.keySet().equals(Set.of("schema","authorizationId","subjectId","scopeType","tenantId","scopeId","tokenSecurityVersion","tokenNotBefore","authenticationUntil","authorityUntil","firstRefreshIssuedAt","refreshGrantUntil","factors"))||!(value.get("schema") instanceof Number n)||n.longValue()!=1||n.doubleValue()!=1)throw rejected();
        long subject=positive(value.get("subjectId"));Instant issued=nullableTime(value.get("firstRefreshIssuedAt")),until=nullableTime(value.get("refreshGrantUntil"));
        var factors=VerifiedJwtFactorClaims.decode(value.get("factors"),now,now);if(factors.isEmpty())throw rejected();var proofs=factors.stream().map(f->new CredentialRealmProof(subject,positive(f.get("credentialId")),positive(f.get("credentialGeneration")),VerifiedJwtFactorClaims.realm((String)f.get("realmKey")),(String)f.get("authority"),Instant.parse((String)f.get("verifiedAt")),VerifiedJwtFactorClaims.origin(f.get("verificationOrigin")))).toList();
        var snapshot=new VerifiedCredentialContext.Snapshot(subject,nullableId(value.get("tenantId")),text(value.get("scopeType")),nullableId(value.get("scopeId")),text(value.get("tokenSecurityVersion")),requiredTime(value.get("tokenNotBefore")),requiredTime(value.get("authenticationUntil")),requiredTime(value.get("authorityUntil")),proofs,VerifiedCredentialContext.Kind.REQUEST);
        return new OriginalAuthenticationGrant(text(value.get("authorizationId")),snapshot,issued,until);
    }
    private static String id(Long id){return id==null?null:Long.toString(id);}
    private static String time(Instant instant){return instant==null?null:instant.toString();}
    private static String text(Object value){if(!(value instanceof String text)||text.isBlank())throw rejected();return text;}
    private static long positive(Object value){String text=text(value);if(!text.matches("[1-9][0-9]{0,18}"))throw rejected();return Long.parseLong(text);}
    private static Long nullableId(Object value){return value==null?null:positive(value);}
    private static Instant nullableTime(Object value){return value==null?null:requiredTime(value);}
    private static Instant requiredTime(Object value){String text=text(value);Instant result=Instant.parse(text);if(!result.toString().equals(text))throw rejected();return result;}
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original OAuth authorization evidence missing or malformed");}
}
