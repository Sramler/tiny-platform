package com.tiny.platform.accesscontrol.domain.model;

/** Carrier names and UI action keys, distinct from permissions, paths and execution points. */
public final class ResourceIdentifier {
    private ResourceIdentifier() {}

    public static boolean isValid(String value) {
        return value != null && value.length() <= 100 && value.matches("[a-z0-9]+(?:-[a-z0-9]+)*");
    }

    public static void require(String value) {
        if (!isValid(value)) {
            throw new IllegalArgumentException("Resource identifiers require 1..100 lowercase letters/digits separated by single hyphens");
        }
    }
}
