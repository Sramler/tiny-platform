package com.tiny.platform.identityaccess.application.model;

/** Scope-owned member summary; shared credential, lockout and global login state never appear. */
public record ScopedUserSummary(String id,String userCode,String username,String displayName,
        String membershipId,String membershipStatus,boolean effectiveActive) {}
