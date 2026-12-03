package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** The same governance source must both allow this command and cover its granted target range. */
public final class GrantAuthorityLimitsGuard {
    private final JdbcGrantAuthorityLimitsStore store;private final OperationRegistry registry;
    private final GrantAuthorityLimitsCodec codec=new GrantAuthorityLimitsCodec();
    public GrantAuthorityLimitsGuard(JdbcTemplate jdbc,OperationRegistry registry){store=new JdbcGrantAuthorityLimitsStore(jdbc,registry);this.registry=Objects.requireNonNull(registry);}
    public void require(Request request,List<Grant> governanceSources,PolicyRelease release,String targetAction,Condition proposed,boolean changingGrantAuthority,java.time.Instant deadline){
        require(request,governanceSources,release,targetAction,proposed,changingGrantAuthority,deadline,null);
    }
    public void require(Request request,List<Grant> governanceSources,PolicyRelease release,String targetAction,Condition proposed,boolean changingGrantAuthority,java.time.Instant deadline,FieldAccess.Rules fields){
        if(!request.action().equals(JdbcGrantAuthorityLimitsStore.ACTION(registry)))throw new IllegalArgumentException("Independent grant authority request required");
        var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.enrich(request,deadline,
            com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDependencies.applicable(request,governanceSources,release.policies(),release.platformConstraints()));
        request=risk.request();if(!request.now().isBefore(risk.validUntil()))throw new AccessDeniedException("Grant authority facts expired");
        if(!request.resourceType().equals(("permission-grant-condition"))
            || !new Text(targetAction).equals(request.facts().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")))))throw new IllegalArgumentException("Grant target action differs from governed command");
        var evaluator=new PolicyDecisionPoint();
        if(evaluator.evaluate(request,governanceSources,release.policies(),release.platformConstraints(),Set.of()).outcome()!=Outcome.ALLOW)throw new AccessDeniedException("GRANT_AUTHORITY_DENIED: current governance decision required");
        var target=registry.requireAction(targetAction);target.attributeSchema().validate(proposed);
        var issuer=Map.<Attribute,Value>of(new Attribute(Namespace.SUBJECT,"id"),new Text(request.subjectId()));
        for(var grant:governanceSources){
            if(evaluator.evaluate(request,List.of(grant),release.policies(),release.platformConstraints(),Set.of()).outcome()!=Outcome.ALLOW)continue;
            if(grant.authorization()==null)throw new AccessDeniedException("Grant authority activation proof required");
            var limits=store.read(grant.authorization().id());codec.validate(limits,registry);
            if(limits.covers(targetAction,target.resourceType(),proposed,issuer,changingGrantAuthority||JdbcGrantAuthorityLimitsStore.requiresLimits(targetAction,registry),fields))return;
        }
        throw new AccessDeniedException("GRANT_RANGE_EXCEEDED: proposed range exceeds current independent grant authority");
    }
}
