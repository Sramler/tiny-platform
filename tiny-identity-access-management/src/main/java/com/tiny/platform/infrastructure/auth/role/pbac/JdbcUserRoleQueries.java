package com.tiny.platform.infrastructure.auth.role.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.transaction.PlatformTransactionManager;
import com.tiny.platform.identityaccess.application.service.UserRoleAssignments.*;
/** User-oriented projection of the same authorized assignment relation. */
public final class JdbcUserRoleQueries {
    private final TenantRoleAssignmentQueries queries;
    public JdbcUserRoleQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        queries=new TenantRoleAssignmentQueries(source,manager,releases,registry,clock,zone,recentAge,audit);
    }
    public List<Assignment> visibleAssignments(long userId) {
        return queries.read(false,userId,false,null,10000).stream().map(r->new Assignment(r.assignmentId(),r.roleId(),r.roleName(),r.status(),r.startsAt(),r.endsAt())).toList();
    }
    public List<Candidate> candidates(long userId,String roleCode,int limit) {
        return queries.read(false,userId,true,roleCode,limit).stream().map(r->new Candidate(r.roleId(),r.roleName())).toList();
    }
}
