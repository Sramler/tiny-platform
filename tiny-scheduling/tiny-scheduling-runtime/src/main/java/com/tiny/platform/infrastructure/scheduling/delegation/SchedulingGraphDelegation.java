package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Fixed graph closure: every referenced published graph and native task definition is captured together. */
public final class SchedulingGraphDelegation {
    private final SchedulingInstanceResourceResolver resources;
    private final JdbcTemplate jdbc;
    public SchedulingGraphDelegation(DataSource source,SchedulingInstanceResourceResolver resources){this.resources=resources;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);}
    public List<DelegationAuthority.Binding> bindings(long version,Long tenant,long subject){
        var result=new LinkedHashSet<DelegationAuthority.Binding>();
        var seen=new HashSet<Long>();var pending=new ArrayDeque<Long>();pending.add(version);
        while(!pending.isEmpty()){
            long current=pending.removeFirst();if(!seen.add(current))continue;
            if(seen.size()>256)throw new SecurityException("Graph delegation exceeds fixed reference budget");
            var graph=resources.graphDefinition(current,tenant);
            result.add(binding(subject,tenant,"chain","version:"+current,graph));
            for(var row:jdbc.queryForList("SELECT task_id,child_version_id FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",current,tenant)){
                if(row.get("task_id")!=null){long task=((Number)row.get("task_id")).longValue();result.add(binding(subject,tenant,"task","graph-task:"+current+":"+task,resources.graphTaskDefinition(current,task,tenant,graph)));if("COVER".equals(jdbc.queryForObject("SELECT block_strategy FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",String.class,task,tenant)))result.add(SchedulingCoverBindings.template(resources.operationRegistry(),resources,task,tenant,subject));}
                if(row.get("child_version_id")!=null)pending.add(((Number)row.get("child_version_id")).longValue());
                if(result.size()>2048)throw new SecurityException("Graph delegation exceeds source claim budget");
            }
        }
        return List.copyOf(result);
    }
    private DelegationAuthority.Binding binding(long actor,Long tenant,String kind,String id,SchedulingInstanceResourceResolver.Actual actual){return new DelegationAuthority.Binding(actor,tenant==null?"PLATFORM":"TENANT",tenant,resources.operationRegistry().requireExecutionPoint((tenant==null?"platform.":"tenant.")+"scheduling."+kind+".execute").action(),SchedulingInstanceResourceResolver.RESOURCE,id,actual.revision(),actual.hash());}
}
