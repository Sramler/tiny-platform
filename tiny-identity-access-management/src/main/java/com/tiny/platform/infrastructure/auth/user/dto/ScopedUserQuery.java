package com.tiny.platform.infrastructure.auth.user.dto;

/** Only account identifier and scope-owned display text may be searched. */
public record ScopedUserQuery(String username,String displayName) {}
