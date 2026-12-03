package com.tiny.platform.infrastructure.auth.resource.pbac;
import java.util.Set;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionInvalidator;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionKeys;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation;
import java.time.*;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class CarrierPbacConfiguration {
    
    
    @Bean public PbacUiActionNavigation pbacUiActionNavigation(PbacMenuNavigation menuNavigation,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacUiActionNavigation(source,manager,releases,registry,clock,ZoneId.of(zone),age,mapper,menuNavigation,record->{Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;audit.log("PBAC_DECISION",tenant,null,null,record.scope().kind().name(),tenant,"ui-action-navigation",((registry).requireExecutionPoints(Set.of("ui-action.navigation.read")).action()),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());});
    }
    @Bean public PbacCarrierAdministration pbacCarrierAdministration(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,MenuConfigVersionInvalidator versions,CarrierHttpBindingOwnership httpBindings,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacCarrierAdministration(source,manager,releases,registry,clock,ZoneId.of(zone),age,mapper,
            record->{Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;audit.log("PBAC_DECISION",tenant,null,null,record.scope().kind().name(),tenant,"leaf-carrier",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());},
            (tenant,actor,kind,action,epoch,before,after)->audit.logCarrierMutation(tenant,actor,kind.key(),action,mapper.writeValueAsString(Map.of("epoch",epoch,"before",before,"after",after))),
            (tenant,actor,reason)->versions.bumpMenuConfigVersion(MenuConfigVersionKeys.fromActiveScope(tenant,tenant==null?"PLATFORM":"TENANT"),reason,actor),httpBindings,
            event->{Long tenant=event.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(event.scope().id()):null;
                audit.logSourcePreconditionRejection(event.actor(),tenant,event.action(),mapper.writeValueAsString(event));});
    }
}
