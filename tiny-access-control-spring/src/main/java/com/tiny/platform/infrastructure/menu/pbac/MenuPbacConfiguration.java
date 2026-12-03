package com.tiny.platform.infrastructure.menu.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionInvalidator;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class MenuPbacConfiguration {
    

    

    @Bean
    public PbacMenuNavigation pbacMenuNavigation(
            DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper, Clock clock,
            @Value("${tiny.pbac.stored-time-zone}") String zone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        String action = registry.requireExecutionPoints(Set.of("menu.navigation.structural", "menu.navigation.tree")).action();
        return new PbacMenuNavigation(source, manager, releases, registry, clock, ZoneId.of(zone), age,
            mapper, record -> {
                var row = navigationEvidence(mapper, record);
                audit.log("PBAC_DECISION", row.tenantId(), null, null, row.scopeType(), row.tenantId(),
                    "menu-navigation", action, row.detail(), row.outcome(), row.reason());
            }, records -> audit.logDecisionBatch("menu-navigation", action, records.stream()
                .map(record -> navigationEvidence(mapper, record)).toList()));
    }

    private static AuthorizationAuditService.DecisionEvidence navigationEvidence(ObjectMapper mapper,
            PbacExecutionService.AuditRecord record) {
        Long tenant = record.scope().kind() == PolicyModel.ScopeKind.TENANT ? Long.valueOf(record.scope().id()) : null;
        return new AuthorizationAuditService.DecisionEvidence(tenant, record.scope().kind().name(),
            mapper.writeValueAsString(record), record.decision().outcome().name(), record.decision().reason());
    }

    @Bean
    public PbacMenuAdministration pbacMenuAdministration(
            DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper, Clock clock,
            MenuConfigVersionInvalidator versions,
            com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration carriers,
            @Value("${tiny.pbac.stored-time-zone}") String zone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacMenuAdministration(source, manager, releases, registry, clock, ZoneId.of(zone), age,
            mapper, record -> {
                Long tenant = record.scope().kind() == PolicyModel.ScopeKind.TENANT
                    ? Long.valueOf(record.scope().id()) : null;
                audit.log("PBAC_DECISION", tenant, null, null, record.scope().kind().name(), tenant,
                    "menu", registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                    mapper.writeValueAsString(record), record.decision().outcome().name(), record.decision().reason());
            }, (tenant, actor, action, epoch, before, after) -> audit.logMenuMutation(tenant, actor, action,
                mapper.writeValueAsString(Map.of("epoch", epoch, "before", before, "after", after))),
            (tenant, actor, reason) -> versions.bumpMenuConfigVersion(
                MenuConfigVersionKeys.fromActiveScope(tenant, tenant == null ? "PLATFORM" : "TENANT"),
                reason, actor), carriers);
    }
}
