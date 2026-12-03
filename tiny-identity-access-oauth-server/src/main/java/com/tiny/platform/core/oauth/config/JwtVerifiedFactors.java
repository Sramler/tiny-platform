package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority;
import java.time.Instant;
import java.util.*;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

/** Reserved original factor+credential evidence. Refresh must preserve original provenance. */
final class JwtVerifiedFactors {
    static final String CLAIM="verified_factors";
    private static final Set<String> ALLOWED=Set.of("FACTOR_PASSWORD","FACTOR_TOTP","FACTOR_OAUTH2","FACTOR_EMAIL","FACTOR_MFA");
    private JwtVerifiedFactors() {}
    static List<Map<String,Object>> forIssuance(JwtEncodingContext context,Authentication principal,long subjectId,Instant now) {
        if(AuthorizationGrantType.REFRESH_TOKEN.equals(context.getAuthorizationGrantType())) {
            var authorization=context.getAuthorization();
            if(authorization==null||authorization.getAccessToken()==null||authorization.getAccessToken().getClaims()==null)return List.of();
            var prior=authorization.getAccessToken();return decode(prior.getClaims().get(CLAIM),now,prior.getToken().getIssuedAt());
        }
        return fromAuthentication(principal,subjectId,now);
    }
    static List<Map<String,Object>> fromAuthentication(Authentication principal,long subjectId,Instant now) {
        if(subjectId<=0||principal==null||!principal.isAuthenticated()||principal instanceof AnonymousAuthenticationToken)return List.of();
        var factors=new TreeMap<String,Instant>();var sources=new HashMap<String,RealmVerifiedFactorAuthority>();var invalid=new HashSet<String>();
        for(var authority:principal.getAuthorities()) {
            if(authority instanceof RealmVerifiedFactorAuthority original){
                var proof=original.proof();var prior=sources.putIfAbsent(proof.factorAuthority(),original);
                if(proof.subjectId()!=subjectId||prior!=null&&!prior.equals(original))invalid.add(proof.factorAuthority());continue;
            }
            String name=authority.getAuthority();if(!ALLOWED.contains(name))continue;
            if(!(authority instanceof FactorGrantedAuthority factor)||factor.getIssuedAt().isAfter(now)){invalid.add(name);continue;}
            var prior=factors.putIfAbsent(name,factor.getIssuedAt());if(prior!=null&&!prior.equals(factor.getIssuedAt()))invalid.add(name);
        }
        var result=new ArrayList<Map<String,Object>>();
        factors.forEach((name,time)->{
            var source=sources.get(name);if(source==null||invalid.contains(name)||!source.proof().verifiedAt().equals(time))return;
            var proof=source.proof();var value=new LinkedHashMap<String,Object>();value.put("authority",name);value.put("verifiedAt",time.toString());value.put("credentialId",Long.toString(proof.credentialId()));value.put("credentialGeneration",Long.toString(proof.credentialGeneration()));value.put("realmKey",proof.realm().key());value.put("verificationOrigin",com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()));result.add(Collections.unmodifiableMap(value));
        });
        return List.copyOf(result);
    }
    static List<Map<String,Object>> decode(Object claim,Instant now,Instant tokenIssuedAt){return com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.decode(claim,now,tokenIssuedAt);}
    static boolean isFactorName(String name){return name!=null&&name.startsWith("FACTOR_");}
}
