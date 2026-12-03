package com.tiny.platform.identityaccess.application.service;

import java.util.Map;

/** Full target snapshots for explicit workflow CAS input; no partial binding set is a replacement. */
public interface WorkflowAccessSnapshots {
    Map<String,Object> role(long roleId);
    Map<String,Object> permission(long permissionId);
}
