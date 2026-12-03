package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * MFA 因子 authority 统一映射。
 *
 * 目标：
 * - 将已完成因子显式映射为 GrantedAuthority，便于 Spring 授权层消费
 * - 因子存在与验证时间分离；恢复/读取不得生成新的验证时间
 */
public final class AuthenticationFactorAuthorities {

    public static final String FACTOR_AUTHORITY_PREFIX = "FACTOR_";

    private AuthenticationFactorAuthorities() {
    }

    public static Collection<? extends GrantedAuthority> augmentAuthorities(
            Collection<? extends GrantedAuthority> authorities,
            Set<MultiFactorAuthenticationToken.AuthenticationFactorType> completedFactors) {
        Map<String, GrantedAuthority> merged = new LinkedHashMap<>();
        if (authorities != null) {
            for (GrantedAuthority authority : authorities) {
                GrantedAuthority normalized = authority;
                if (normalized == null || normalized.getAuthority() == null || normalized.getAuthority().isBlank()) {
                    continue;
                }
                merged.merge(
                        normalized.getAuthority(),
                        normalized,
                        AuthenticationFactorAuthorities::preferAuthority
                );
            }
        }
        if (completedFactors != null) {
            for (MultiFactorAuthenticationToken.AuthenticationFactorType factor : completedFactors) {
                String factorAuthority = toAuthority(factor);
                if (factorAuthority != null) {
                    merged.putIfAbsent(factorAuthority, new SimpleGrantedAuthority(factorAuthority));
                }
            }
        }
        return List.copyOf(merged.values());
    }

    public static boolean hasFactor(Authentication authentication,
                                    MultiFactorAuthenticationToken.AuthenticationFactorType factor) {
        if (authentication == null || factor == null || factor == MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN) {
            return false;
        }
        return extractFactors(authentication).contains(factor);
    }

    public static boolean hasAnyFactor(Authentication authentication) {
        return !extractFactors(authentication).isEmpty();
    }

    public static EnumSet<MultiFactorAuthenticationToken.AuthenticationFactorType> extractFactors(Authentication authentication) {
        EnumSet<MultiFactorAuthenticationToken.AuthenticationFactorType> factors =
                EnumSet.noneOf(MultiFactorAuthenticationToken.AuthenticationFactorType.class);
        if (authentication == null) {
            return factors;
        }

        Collection<? extends GrantedAuthority> authorities = authentication.getAuthorities();
        if (authorities != null) {
            for (GrantedAuthority authority : authorities) {
                MultiFactorAuthenticationToken.AuthenticationFactorType factor = fromAuthority(
                        authority == null ? null : authority.getAuthority()
                );
                if (factor != MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN) {
                    factors.add(factor);
                }
            }
        }

        if (authentication instanceof MultiFactorAuthenticationToken mfaToken) {
            factors.addAll(mfaToken.getCompletedFactors());
        }

        return factors;
    }

    /** RFC 8176 method references supported by the native credential verifiers. */
    public static List<String> toAmr(List<CredentialRealmProof> verifiedProofs) {
        var methods = new TreeSet<String>();
        for (CredentialRealmProof proof : verifiedProofs) {
            switch (proof.factorAuthority()) {
                case "FACTOR_PASSWORD" -> methods.add("pwd");
                case "FACTOR_TOTP" -> methods.add("otp");
            }
        }
        return new ArrayList<>(methods);
    }

    public static String toAuthority(MultiFactorAuthenticationToken.AuthenticationFactorType factor) {
        if (factor == null || factor == MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN) {
            return null;
        }
        return FACTOR_AUTHORITY_PREFIX + factor.name();
    }

    public static MultiFactorAuthenticationToken.AuthenticationFactorType fromAuthority(String authority) {
        if (authority == null || authority.isBlank()) {
            return MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN;
        }
        String normalized = authority.trim().toUpperCase(Locale.ROOT);
        if (!normalized.startsWith(FACTOR_AUTHORITY_PREFIX)) {
            return MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN;
        }
        return MultiFactorAuthenticationToken.AuthenticationFactorType.from(
                normalized.substring(FACTOR_AUTHORITY_PREFIX.length())
        );
    }

    /** Called only after the authentication provider has actually verified these factors. */
    public static Collection<? extends GrantedAuthority> recordVerifiedFactors(
            Collection<? extends GrantedAuthority> authorities,
            List<CredentialRealmProof> originalProofs) {
        var proofs=java.util.List.copyOf(originalProofs);
        if(proofs.isEmpty()||proofs.size()>5)throw new IllegalArgumentException("Original verified credential evidence required");
        Map<String,GrantedAuthority> result=new LinkedHashMap<>();
        augmentAuthorities(authorities,Set.of()).stream()
            .filter(a->!(a instanceof RealmVerifiedFactorAuthority)&&!a.getAuthority().startsWith(FACTOR_AUTHORITY_PREFIX)
                &&!a.getAuthority().startsWith("VERIFIED_CREDENTIAL:"))
            .forEach(a->result.put(a.getAuthority(),a));
        var names=new java.util.HashSet<String>();long actor=proofs.getFirst().subjectId();
        for(var proof:proofs){
            if(proof.subjectId()!=actor||!names.add(proof.factorAuthority()))throw new IllegalArgumentException("One original proof per factor and actor required");
            result.put(proof.factorAuthority(),FactorGrantedAuthority.withAuthority(proof.factorAuthority()).issuedAt(proof.verifiedAt()).build());
            var original=new RealmVerifiedFactorAuthority(proof);result.put(original.getAuthority(),original);
        }
        return List.copyOf(result.values());
    }

    /** Reloading role authorities must retain factor timestamps, but must not retain old grants. */
    public static Collection<? extends GrantedAuthority> retainFactors(
            Collection<? extends GrantedAuthority> previous,
            Collection<? extends GrantedAuthority> current) {
        List<GrantedAuthority> result = new ArrayList<>();
        if (current != null) { result.addAll(current); }
        if (previous != null) {
            previous.stream().filter(a -> a instanceof RealmVerifiedFactorAuthority || a instanceof FactorGrantedAuthority).forEach(result::add);
        }
        return augmentAuthorities(result, Set.of());
    }

    private static GrantedAuthority preferAuthority(GrantedAuthority existing, GrantedAuthority candidate) {
        if (existing instanceof FactorGrantedAuthority existingFactor) {
            if (candidate instanceof FactorGrantedAuthority candidateFactor
                    && candidateFactor.getIssuedAt().isAfter(existingFactor.getIssuedAt())) {
                return candidateFactor;
            }
            return existing;
        }
        if (candidate instanceof FactorGrantedAuthority) {
            return candidate;
        }
        return existing != null ? existing : candidate;
    }
}
