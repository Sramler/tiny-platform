package com.tiny.platform.accesscontrol.domain.model;

import java.util.Locale;

/** Supported role-constraint relations, shared by read and mutation commands. */
public enum RoleConstraintKind {
    HIERARCHY, MUTEX, PREREQUISITE, CARDINALITY;
    public String key() { return name().toLowerCase(Locale.ROOT); }
}
