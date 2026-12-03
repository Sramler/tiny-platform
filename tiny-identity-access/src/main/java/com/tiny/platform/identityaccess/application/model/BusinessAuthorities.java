package com.tiny.platform.identityaccess.application.model;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Business actions presented by an authenticated identity in its active scope. */
public final class BusinessAuthorities {
    private BusinessAuthorities() {}

    public static boolean isBusinessAction(String value) {
        return PolicyModel.isCanonicalAction(value);
    }

    /**
     * Call only for verified tokens. Treat an older token's explicit permissions array as
     * its business authority ceiling, even when its authorities array contains more values.
     */
    public static List<String> fromSignedClaims(Map<String, ?> claims) {
        Object source = claims.get(claims.containsKey("permissions") ? "permissions" : "authorities");
        if (!(source instanceof Collection<?> values)) {
            return List.of();
        }
        return values.stream().filter(String.class::isInstance).map(String.class::cast)
            .filter(BusinessAuthorities::isBusinessAction).distinct().sorted().toList();
    }
}
