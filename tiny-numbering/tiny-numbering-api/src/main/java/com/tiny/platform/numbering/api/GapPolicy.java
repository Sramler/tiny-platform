package com.tiny.platform.numbering.api;

public enum GapPolicy {
    ALLOW_WITH_AUDIT, DETECT_AND_ALERT, REGULATED_LEDGER,
    /** Only numbers released before business binding may be reused, oldest first. */
    REUSE_RELEASED
}
