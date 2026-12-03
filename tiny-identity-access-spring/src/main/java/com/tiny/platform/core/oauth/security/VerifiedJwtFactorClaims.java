package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;

/** Strict native signed authentication provenance; old timestamp-only factors are UNKNOWN. */
public final class VerifiedJwtFactorClaims {
    private static final Set<String> ALLOWED=Set.of("FACTOR_PASSWORD","FACTOR_TOTP","FACTOR_OAUTH2","FACTOR_EMAIL","FACTOR_MFA");
    private static final Set<String> KEYS=Set.of("authority","verifiedAt","credentialId","credentialGeneration","realmKey","verificationOrigin");
    private VerifiedJwtFactorClaims() {}
    public static List<Map<String,Object>> decode(Object claim,Instant now,Instant tokenIssuedAt){
        if(!(claim instanceof List<?> values)||values.isEmpty()||values.size()>ALLOWED.size()||tokenIssuedAt==null)return List.of();
        var result=new ArrayList<Map<String,Object>>();var names=new HashSet<String>();
        for(var value:values){
            if(!(value instanceof Map<?,?> item)||!item.keySet().equals(KEYS)||!(item.get("authority") instanceof String authority)||!ALLOWED.contains(authority)||!names.add(authority))return List.of();
            if(!(item.get("verifiedAt") instanceof String timestamp))return List.of();
            Instant verifiedAt;try{verifiedAt=Instant.parse(timestamp);}catch(java.time.format.DateTimeParseException invalid){return List.of();}
            if(!verifiedAt.toString().equals(timestamp)||verifiedAt.isBefore(Instant.EPOCH)||verifiedAt.isAfter(now)||verifiedAt.getEpochSecond()>tokenIssuedAt.getEpochSecond())return List.of();
            Long credential=positive(item.get("credentialId")),generation=positive(item.get("credentialGeneration"));
            if(credential==null||generation==null||!(item.get("realmKey") instanceof String realmKey))return List.of();
            try{realm(realmKey);var origin=origin(item.get("verificationOrigin"));if(verifiedAt.isBefore(origin.globalNotBefore())||verifiedAt.isBefore(origin.scopeNotBefore()))return List.of();}catch(RuntimeException invalid){return List.of();}
            var accepted=new LinkedHashMap<String,Object>();accepted.put("authority",authority);accepted.put("verifiedAt",timestamp);accepted.put("credentialId",credential.toString());accepted.put("credentialGeneration",generation.toString());accepted.put("realmKey",realmKey);accepted.put("verificationOrigin",encodeOrigin(origin(item.get("verificationOrigin"))));result.add(Collections.unmodifiableMap(accepted));
        }
        return List.copyOf(result);
    }
    public static List<GrantedAuthority> authorities(List<Map<String,Object>> factors,long subject){
        var authorities=new ArrayList<GrantedAuthority>();
        for(var factor:factors){
            String authority=(String)factor.get("authority");Instant at=Instant.parse((String)factor.get("verifiedAt"));
            authorities.add(FactorGrantedAuthority.withAuthority(authority).issuedAt(at).build());
            authorities.add(new RealmVerifiedFactorAuthority(new CredentialRealmProof(subject,Long.parseLong((String)factor.get("credentialId")),Long.parseLong((String)factor.get("credentialGeneration")),realm((String)factor.get("realmKey")),authority,at,origin(factor.get("verificationOrigin")))));
        }
        return List.copyOf(authorities);
    }
    public static CredentialRealmProof.Realm realm(String key){
        if("GLOBAL".equals(key))return new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null);
        if("PLATFORM".equals(key))return new CredentialRealmProof.Realm(CredentialRealmProof.Kind.PLATFORM,null);
        if(key!=null&&key.matches("TENANT:[1-9][0-9]{0,18}"))return new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT,Long.parseLong(key.substring(7)));
        throw new IllegalArgumentException("Canonical native credential realm required");
    }
    private static final Set<String> ORIGIN_KEYS=Set.of("globalVersion","globalNotBefore","scopeType","tenantId","scopeId","scopeVersion","scopeNotBefore");
    public static CredentialRealmProof.VerificationOrigin origin(Object value){
        if(!(value instanceof Map<?,?> m)||!m.keySet().equals(ORIGIN_KEYS))throw new IllegalArgumentException("Exact original strong-state fields required");
        String globalVersion=canonicalVersion(m.get("globalVersion")),scopeVersion=canonicalVersion(m.get("scopeVersion"));
        String type=m.get("scopeType") instanceof String t?t:null;
        Long tenant=m.get("tenantId")==null?null:positive(m.get("tenantId"));
        Long scope=m.get("scopeId")==null?null:positive(m.get("scopeId"));
        if(m.get("tenantId")!=null&&tenant==null||m.get("scopeId")!=null&&scope==null)throw new IllegalArgumentException("Canonical scope IDs required");
        return new CredentialRealmProof.VerificationOrigin(globalVersion,canonicalInstant(m.get("globalNotBefore")),type,tenant,scope,scopeVersion,canonicalInstant(m.get("scopeNotBefore")));
    }
    public static Map<String,Object> encodeOrigin(CredentialRealmProof.VerificationOrigin origin){
        var value=new LinkedHashMap<String,Object>();value.put("globalVersion",origin.globalVersion());value.put("globalNotBefore",origin.globalNotBefore().toString());value.put("scopeType",origin.scopeType());value.put("tenantId",origin.tenantId()==null?null:origin.tenantId().toString());value.put("scopeId",origin.scopeId()==null?null:origin.scopeId().toString());value.put("scopeVersion",origin.scopeVersion());value.put("scopeNotBefore",origin.scopeNotBefore().toString());return Collections.unmodifiableMap(value);
    }
    private static String canonicalVersion(Object value){if(!(value instanceof String text)||!text.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Original version required");return text;}
    private static Instant canonicalInstant(Object value){if(!(value instanceof String text))throw new IllegalArgumentException("Original cutoff required");Instant at=Instant.parse(text);if(!at.toString().equals(text))throw new IllegalArgumentException("Canonical cutoff required");return at;}
    private static Long positive(Object value){
        if(!(value instanceof String text)||!text.matches("[1-9][0-9]{0,18}"))return null;
        try{return Long.parseLong(text);}catch(NumberFormatException invalid){return null;}
    }
}
