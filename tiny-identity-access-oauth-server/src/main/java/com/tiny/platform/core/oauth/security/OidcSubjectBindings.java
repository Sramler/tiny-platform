package com.tiny.platform.core.oauth.security;

/** Resolves the permanent public subject for an already verified local identity at this issuer. */
@FunctionalInterface
public interface OidcSubjectBindings {
    String resolve(String issuer, long verifiedUserId);
}
