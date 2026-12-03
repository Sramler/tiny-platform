package com.tiny.platform.infrastructure.auth.role.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.transaction.PlatformTransactionManager;
import com.tiny.platform.identityaccess.application.service.RoleMemberQueries;
/** Role-oriented projection; shared repository retains object policy and target locking. */
public final class JdbcRoleMemberQueries implements RoleMemberQueries {
    private final TenantRoleAssignmentQueries queries;
    public JdbcRoleMemberQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        queries=new TenantRoleAssignmentQueries(source,manager,releases,registry,clock,zone,recentAge,audit);
    }
    @Override public List<Member> visibleMembers(long roleId) {
        return queries.read(true,roleId,false,null,10000).stream().map(r->new Member(r.assignmentId(),r.userId(),r.username(),r.status(),r.startsAt(),r.endsAt())).toList();
    }
    @Override public List<Candidate> candidates(long roleId,String username,int limit) {
        return queries.read(true,roleId,true,username,limit).stream().map(r->new Candidate(r.userId(),r.username())).toList();
    }
}
