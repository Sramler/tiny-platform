package com.tiny.platform.identityaccess.domain.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Set;

/** The existing token-security-v1 fingerprint; shared by admission and transactional current reads. */
public final class TokenSecurityStates {
    private TokenSecurityStates() {}
    public static TokenSecurityState effective(long userId, Long tenantId, String scopeType, Long scopeId,
            long globalVersion, long scopeVersion, LocalDateTime globalNotBefore, LocalDateTime scopeNotBefore) {
        if(userId<=0 || globalVersion<=0 || scopeVersion<=0 || scopeType==null || !Set.of("TENANT","PLATFORM").contains(scopeType)
                || globalNotBefore==null || scopeNotBefore==null
                || ("TENANT".equals(scopeType) && (tenantId==null || tenantId<=0 || !tenantId.equals(scopeId)))
                || ("PLATFORM".equals(scopeType) && (tenantId!=null || scopeId!=null)))
            throw new IllegalArgumentException("Exact native strong token state required");
        String canonical=String.join("|","token-security-v1",Long.toString(userId),scopeType,
                Long.toString(tenantId==null?0:tenantId),Long.toString(scopeId==null?0:scopeId),
                Long.toString(globalVersion),Long.toString(scopeVersion),
                Long.toString(globalNotBefore.toInstant(ZoneOffset.UTC).getEpochSecond()),
                Long.toString(scopeNotBefore.toInstant(ZoneOffset.UTC).getEpochSecond()));
        try {
            String version=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
            return new TokenSecurityState(userId,tenantId,scopeType,scopeId,version,
                    globalNotBefore.isAfter(scopeNotBefore)?globalNotBefore:scopeNotBefore,globalVersion,scopeVersion);
        } catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
