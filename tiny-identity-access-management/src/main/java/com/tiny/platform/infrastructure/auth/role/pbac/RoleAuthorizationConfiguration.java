package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentRequestAuthorization;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.identityaccess.application.service.GrantConditionCommands;
import com.tiny.platform.identityaccess.application.service.RolePermissionChanges;
import com.tiny.platform.identityaccess.application.service.RoleQueries;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentPlatformRoleGrantReader;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import java.util.function.Consumer;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;

/** Composition of role use cases; durable decision formatting and runtime settings have one owner. */
@Configuration(proxyBeanMethods=false)
public class RoleAuthorizationConfiguration {
    private final OperationRegistry registry;
    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;
    private final java.time.Clock clock = java.time.Clock.systemUTC();
    private final java.time.ZoneId zone;
    private final java.time.Duration recentAge;

    public RoleAuthorizationConfiguration(OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        this.registry=java.util.Objects.requireNonNull(registry);
        this.audit=java.util.Objects.requireNonNull(audit);
        this.mapper=java.util.Objects.requireNonNull(mapper);
        this.zone=java.time.ZoneId.of(storedTimeZone);
        this.recentAge=freshness.sensitiveTotp();
    }
    private Consumer<PbacExecutionService.AuditRecord> decisionAudit(String resource, boolean roleTarget) {
        return record -> {
            boolean tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT;
            Long tenantId=tenant?Long.valueOf(record.scope().id()):null;
            audit.log("PBAC_DECISION",tenantId,null,roleTarget?Long.valueOf(record.invocation().resourceId()):null,
                record.scope().kind().name(),tenantId,resource,
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());
        };
    }
    @Bean public RoleQueries roleQueries(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcRoleQueries(source,manager,releases,registry,clock,zone,
            decisionAudit("managed-role", false));
    }

    @Bean public com.tiny.platform.identityaccess.application.service.RolePermissionChanges rolePermissionChanges(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcRolePermissionChanges(source,manager,releases,registry,clock,zone,recentAge,
            decisionAudit("role-permission", false),
            record->audit.logRolePermissionMutation(record.tenantId(),record.roleId(),((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()),mapper.writeValueAsString(record),record.before().equals(record.after())));
    }

    @Bean public com.tiny.platform.identityaccess.application.service.RolePermissionQueries rolePermissionQueries(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcRolePermissionQueries(source,manager,releases,registry,clock,zone,
            decisionAudit("role-permission", true));
    }

    @Bean public com.tiny.platform.identityaccess.application.service.RoleDefinitions roleDefinitions(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcRoleDefinitions(source,manager,releases,registry,clock,zone,recentAge,
            decisionAudit("managed-role", false),
            record->audit.logRoleDefinitionMutation(record.tenantId(),record.roleId(),record.action(),mapper.writeValueAsString(record)));
    }

    @Bean public RoleMemberQueries roleMemberQueries(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcRoleMemberQueries(source,manager,releases,registry,clock,zone,recentAge,
            decisionAudit("role-member", false));
    }

    @Bean public RoleMemberChanges roleMemberChanges(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,
            RoleConstraintService constraints) {
        return new JdbcRoleMemberChanges(source,manager,releases,registry,clock,zone,recentAge,constraints,
            decisionAudit("role-member", false),
            record->audit.logRoleMemberMutation(record.tenant(),record.role(),((registry).requireExecutionPoints(Set.of("role.members.change")).action()),mapper.writeValueAsString(record)));
    }

    @Bean public UserRoleAssignments userRoleAssignments(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,
            RoleConstraintService constraints) {
        return new JdbcUserRoleAssignments(source,manager,releases,registry,clock,zone,recentAge,constraints,
            decisionAudit("user-role", false),
            record->audit.logUserRoleMutation(record.tenant(),record.user(),((registry).requireExecutionPoints(Set.of("user.roles.change")).action()),mapper.writeValueAsString(record)));
    }

    @Bean public GrantConditionCommands grantConditionCommands(DataSource source,
            PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,
            RolePermissionChanges changes) {
        return new JdbcGrantConditionCommands(source,manager,releases,registry,changes,clock,
            zone,recentAge,
            decisionAudit("permission-grant-condition", false),
            mutation->audit.logRolePermissionMutation(mutation.tenantId(),mutation.roleId(),((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),
                mapper.writeValueAsString(mutation),false));
    }

    @Bean
    public JdbcPlatformRoleChanges platformRoleChanges(DataSource source,
            org.springframework.transaction.PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        return new JdbcPlatformRoleChanges(source,manager,releases,registry,clock,zone,recentAge,
            decisionAudit("platform-role-change", false),
            record->{
                String evidence=mapper.writeValueAsString(record);
                if(evidence.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1_048_576)
                    throw new IllegalStateException("Role change evidence exceeds budget");
                audit.logPbacMutation(record.target(),null,((registry).requireExecutionPoints(Set.of("platform-user.roles.change","platform-user.roles.precheck")).action()),
                    evidence,record.before().equals(record.after()));
            });
    }

    @Bean
    public com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService platformRoleLookupService(DataSource source,
            org.springframework.transaction.PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases) {
        
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleCatalogExecutor(source,manager,releases,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,zone,clock),registry,clock,
            decisionAudit("platform-role-catalog", false));
    }

    @Bean("platformRoleApprovalExecution")
    public RoleAssignmentRequestAuthorization platformRoleApprovalExecution(DataSource dataSource,
            JdbcPolicyReleaseStore store,
            jakarta.persistence.EntityManager entityManager,
            java.util.List<com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects.WorkflowCandidateRoles> candidateRoles) {
        var grants = new JdbcCurrentPlatformRoleGrantReader(dataSource, zone);
        return new JdbcPlatformRoleApprovalExecutor(dataSource, store, registry, grants, clock, zone, recentAge,
            new PlatformRoleApprovalDecisionAudit(audit, mapper,registry),
            new PlatformRoleApprovalMutationAudit(dataSource, entityManager, audit, mapper,registry), candidateRoles);
    }
}
