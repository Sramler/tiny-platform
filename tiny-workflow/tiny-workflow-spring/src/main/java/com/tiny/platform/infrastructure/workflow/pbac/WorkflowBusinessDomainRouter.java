package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.workflow.api.WorkflowBusinessDomainAdapter;
import com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;

/** One domain implementation per fixed deployed business family. */
public final class WorkflowBusinessDomainRouter implements WorkflowBusinessDomainCommands {
    private final Map<String,WorkflowBusinessDomainAdapter> adapters;
    public WorkflowBusinessDomainRouter(Collection<WorkflowBusinessDomainAdapter> contributions,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){
        var registered=new HashMap<String,WorkflowBusinessDomainAdapter>();
        for(var adapter:contributions)for(var key:adapter.processKeys()){
            if(com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,key).isEmpty()
                    || registered.putIfAbsent(key,adapter)!=null)throw new IllegalStateException("Unknown or duplicate workflow domain adapter: "+key);
        }
        adapters=Map.copyOf(registered);
    }
    private WorkflowBusinessDomainAdapter require(String key){
        var adapter=adapters.get(key);if(adapter==null)throw new AccessDeniedException("Native delegated workflow domain command unavailable: "+key);return adapter;
    }
    @Override public List<DelegationAuthority.Binding> bindings(Submission submission){
        var claims=require(submission.processKey()).bindings(submission);
        if(claims==null || claims.isEmpty())throw new IllegalStateException("Every workflow business mutation requires explicit domain claims");
        return DelegationAuthority.checkedBindings(claims);
    }
    @Override public Map<String,Object> execute(Command command){return require(command.processKey()).execute(command);}
}
