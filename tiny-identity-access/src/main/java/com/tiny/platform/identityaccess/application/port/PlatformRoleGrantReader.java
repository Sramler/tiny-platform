package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.List;

/** Direct platform assignments only; never interprets organization membership as a role source. */
public interface PlatformRoleGrantReader {
    record GrantView(long assignmentId, long effectiveRoleId, long permissionId, String action,
                     Instant startsAt, Instant endsAt, long rolePermissionId, String conditionDocument, String authorizationDocument) {
        public GrantView(long assignmentId,long effectiveRoleId,long permissionId,String action,Instant startsAt,Instant endsAt,long rolePermissionId,String conditionDocument) {
            this(assignmentId,effectiveRoleId,permissionId,action,startsAt,endsAt,rolePermissionId,conditionDocument,null);
        }
        public GrantView {
            if (rolePermissionId <= 0 || conditionDocument == null || conditionDocument.isBlank() || conditionDocument.length() > 65536
                    || assignmentId <= 0 || effectiveRoleId <= 0 || permissionId <= 0 || action == null
                    || startsAt == null || endsAt == null || !startsAt.isBefore(endsAt)) {
                throw new IllegalArgumentException("Incomplete platform grant source");
            }
        }
    }

    /** Returns each source independently; inheritance must not merge source validity windows. */
    List<GrantView> read(long subjectId, String action, Instant now);
}
