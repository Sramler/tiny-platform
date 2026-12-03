package com.tiny.platform.identityaccess.application.service;

import java.time.LocalDateTime;
import java.util.List;

public interface RoleMemberQueries {
    record Member(long assignmentId,long userId,String username,String status,LocalDateTime startsAt,LocalDateTime endsAt) {}
    /** Visible direct tenant assignments only; never a full replacement command. */
    List<Member> visibleMembers(long roleId);
    record Candidate(long userId,String username) {}
    List<Candidate> candidates(long roleId,String username,int limit);
}
