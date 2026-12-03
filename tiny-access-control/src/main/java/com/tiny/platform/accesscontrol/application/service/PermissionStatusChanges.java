package com.tiny.platform.accesscontrol.application.service;

public interface PermissionStatusChanges {
    void update(long permissionId,boolean enabled);
}
