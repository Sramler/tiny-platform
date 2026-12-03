package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.List;

/** Current direct-user tenant role sources. This is capability evidence, never an object ALLOW. */
public interface TenantRoleGrantReader {
    record GrantView(long subjectId, long tenantId, long membershipId, long assignmentId,
                     long effectiveRoleId, long permissionId, String action, Instant startsAt, Instant endsAt, long rolePermissionId, String conditionDocument, String authorizationDocument) {
        public GrantView(long subjectId,long tenantId,long membershipId,long assignmentId,long effectiveRoleId,long permissionId,String action,Instant startsAt,Instant endsAt,long rolePermissionId,String conditionDocument) {
            this(subjectId,tenantId,membershipId,assignmentId,effectiveRoleId,permissionId,action,startsAt,endsAt,rolePermissionId,conditionDocument,null);
        }
        public GrantView {
            if (rolePermissionId <= 0 || conditionDocument == null || conditionDocument.isBlank() || conditionDocument.length() > 65536
                    || subjectId <= 0 || tenantId <= 0 || membershipId <= 0 || assignmentId <= 0
                    || effectiveRoleId <= 0 || permissionId <= 0 || action == null
                    || !action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}")
                    || startsAt == null || endsAt == null || !startsAt.isBefore(endsAt)) {
                throw new IllegalArgumentException("Incomplete tenant grant source");
            }
        }
    }

    /** Caller supplies trusted active tenant; object policies and commit fencing remain mandatory. */
    List<GrantView> read(long subjectId, long tenantId, String action, Instant now);
}
