package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.nio.charset.StandardCharsets;

/** Shared strict source-condition decoder. Missing native evidence never means unconditional. */
public final class GrantSourceConditions {
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    private GrantSourceConditions() {}
    public static PolicyModel.SourceAuthorization authorization(String document) {
        if (document == null) return null;
        return CODEC.decodeSourceAuthorization(document.getBytes(StandardCharsets.UTF_8));
    }
    public static PolicyModel.Condition decode(String document) {
        if(document==null || document.isBlank()) throw new IllegalArgumentException("Explicit native grant condition required");
        return CODEC.decodeCondition(document.getBytes(StandardCharsets.UTF_8));
    }
}
