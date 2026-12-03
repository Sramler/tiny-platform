package com.tiny.platform.identityaccess.application.model;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Roles are exact identifiers assigned to the identity in its active scope. */
public final class IdentityRoles {
    private static final int MAX_ROLE_CODE_LENGTH = 50;

    private IdentityRoles() {}

    /** Read only from an already verified token. An explicit roles claim supersedes the legacy claim. */
    public static List<String> fromSignedClaims(Map<String, ?> claims) {
        Object value = claims.get(claims.containsKey("roles") ? "roles" : "roleCodes");
        return value instanceof Collection<?> roles ? fromRoleCodes(roles) : List.of();
    }

    /** Preserve the stored spelling of existing role codes. Never coerce a claim into a role name. */
    public static List<String> fromRoleCodes(Collection<?> roles) {
        var codes = new TreeSet<String>();
        for (Object entry : roles) {
            if (!(entry instanceof String code) || code.isEmpty()
                    || code.codePointCount(0, code.length()) > MAX_ROLE_CODE_LENGTH
                    || Character.isSpaceChar(code.codePointAt(0)) || Character.isSpaceChar(code.codePointBefore(code.length()))
                    || code.codePoints().anyMatch(Character::isISOControl)) {
                return List.of();
            }
            codes.add(code);
        }
        return List.copyOf(codes);
    }
}
