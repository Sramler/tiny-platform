package com.tiny.platform.identityaccess.application.service;
import com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta;
import java.time.LocalDateTime;
import java.util.List;
public interface UserRoleAssignments {
    record Assignment(long assignmentId,long roleId,String roleName,String status,LocalDateTime startsAt,LocalDateTime endsAt) {}
    record Candidate(long roleId,String roleName) {}
    List<Assignment> visibleAssignments(long userId);
    List<Candidate> candidates(long userId,String roleCode,int limit);
    void change(long userId,UserRoleDelta delta);
}
