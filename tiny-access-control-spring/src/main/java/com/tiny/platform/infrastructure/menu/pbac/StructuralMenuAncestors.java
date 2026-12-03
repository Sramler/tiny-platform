package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;

/** Derived navigation structure only. The caller must already have authorized each leaf in its held transaction. */
final class StructuralMenuAncestors {
    record Closure(Map<Long,MenuView> rows,Map<Long,Long> allowedDescendantWitnesses){Closure{rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));allowedDescendantWitnesses=Map.copyOf(allowedDescendantWitnesses);}}
    static Closure close(Long exactTenant, Collection<MenuView> allowedLeaves, Collection<MenuView> heldDirectories, java.util.function.Predicate<MenuView> denyFree) {
        if (allowedLeaves.size()>1000 || heldDirectories.size()>1000)
            throw new AccessDeniedException("Structural navigation budget exceeded");
        var directories=new HashMap<Long,MenuView>();
        for(var row:heldDirectories) {
            if(!Objects.equals(row.tenantId(),exactTenant) || !Objects.equals(row.resourceLevel(),exactTenant==null?"PLATFORM":"TENANT")
                    || row.type()!=0 || !row.enabled() || row.projectionKind()!=MenuView.ProjectionKind.MENU
                    || directories.put(row.id(),row)!=null)
                throw new AccessDeniedException("Structural directory facts invalid");
        }
        var authorizedPages=new HashMap<Long,MenuView>();
        for(var page:allowedLeaves)authorizedPages.put(page.id(),page);
        var result=new LinkedHashMap<Long,MenuView>();var witnesses=new HashMap<Long,Long>();
        for(var leaf:allowedLeaves) {
            if(leaf.type()!=1 || !leaf.enabled() || !Objects.equals(leaf.tenantId(),exactTenant)
                    || !Objects.equals(leaf.resourceLevel(),exactTenant==null?"PLATFORM":"TENANT")
                    || leaf.projectionKind()!=MenuView.ProjectionKind.MENU)
                throw new AccessDeniedException("Authorized navigation leaf facts invalid");
            var chain=new ArrayList<MenuView>();var seen=new HashSet<Long>();seen.add(leaf.id());Long parent=leaf.parentId();
            boolean rooted=true;
            while(parent!=null) {
                if(!seen.add(parent) || seen.size()>64)throw new AccessDeniedException("Invalid structural navigation hierarchy");
                var authorizedParent=authorizedPages.get(parent);
                if(authorizedParent!=null){ chain.add(authorizedParent); parent=authorizedParent.parentId(); continue; }
                var directory=directories.get(parent);
                if(directory==null){rooted=false;break;}
                if(!localPath(directory.url()))throw new AccessDeniedException("Invalid structural navigation path");
                if(!denyFree.test(directory)){rooted=false;break;}
                chain.add(directory);parent=directory.parentId();
            }
            // Never promote a child of a missing/foreign/unauthorized parent into a root.
            if(!rooted)continue;
            result.putIfAbsent(leaf.id(),leaf);
            for(var row:chain) {
                if(row.type()==1){result.putIfAbsent(row.id(),row);continue;}
                witnesses.putIfAbsent(row.id(),leaf.id());
                result.putIfAbsent(row.id(), new MenuView(row.id(),row.tenantId(),row.resourceLevel(),row.name(),row.title(),row.url(),row.icon(),
                    row.showIcon(),row.sort(),"","",row.hidden(),false,0,row.parentId(),true,null,false,List.of(),MenuView.ProjectionKind.STRUCTURAL_ANCESTOR));
            }
            if(result.size()>1000)throw new AccessDeniedException("Structural navigation budget exceeded");
        }
        return new Closure(result,witnesses);
    }
    static boolean noExplicitDeny(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request request,
            com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle, java.time.Instant until) {
        var denyPolicies=bundle.candidates(request).stream().filter(policy->policy.effect()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.DENY).toList();
        var decision=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(request,List.of(),denyPolicies,bundle.platformConstraints(),Set.of(),until);
        return decision.outcome()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.NOT_APPLICABLE;
    }
    private static boolean localPath(String path){return path!=null && path.startsWith("/") && !path.startsWith("//") && !path.contains("\\") && !path.contains("?") && !path.contains("#") && path.codePoints().noneMatch(Character::isISOControl);}
}
