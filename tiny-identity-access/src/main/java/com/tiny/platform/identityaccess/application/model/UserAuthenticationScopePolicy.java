package com.tiny.platform.identityaccess.application.model;

/** Authentication-method policy projection for one tenant scope. */
public record UserAuthenticationScopePolicy(
        Long userId,
        Long scopeTenantId,
        String authenticationProvider,
        String authenticationType,
        Boolean isPrimaryMethod,
        Boolean isMethodEnabled,
        Integer authenticationPriority) {
}
