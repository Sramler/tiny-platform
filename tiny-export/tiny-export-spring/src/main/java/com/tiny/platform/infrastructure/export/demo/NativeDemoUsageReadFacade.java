package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow;
import org.springframework.beans.factory.ObjectProvider;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
/** Read/status authority is independent from the opaque prepare/commit write port. */
final class NativeDemoUsageReadFacade implements NativeDemoUsageCommands {
 private final JdbcNativeDemoUsageRows rows;private final JdbcNativeDemoGenerationStore generations;private final NativeDemoUsageAuthority authority;
 private final ObjectProvider<DemoUsageApprovalWorkflow> workflow;
 NativeDemoUsageReadFacade(JdbcNativeDemoUsageRows rows,JdbcNativeDemoGenerationStore generations,NativeDemoUsageAuthority authority,
                           ObjectProvider<DemoUsageApprovalWorkflow> workflow){
  this.rows=Objects.requireNonNull(rows);
  this.generations=Objects.requireNonNull(generations);
  this.authority=Objects.requireNonNull(authority);
  this.workflow=Objects.requireNonNull(workflow);
 }
 public Optional<DemoUsageApprovalWorkflow.Diagram> approvalDiagram(String id,String instanceId){
  return rows.approvalDiagram(id,instanceId,workflow::getIfAvailable);
 }
 public Page editCandidates(Map<String,Object> filters,int page,int size){return rows.editCandidates(filters,page,size);}
 public Page listForEdit(Map<String,Object> filters,int page,int size){return rows.listForEdit(filters,page,size);}
 public Page list(Map<String,Object> filters,int page,int size){return rows.list(filters,page,size);}
 public Optional<Row> read(String id){return rows.read(id);}
 public Optional<Row> readForEdit(String id){return rows.readForEdit(id);}
 public GenerationSubmitted generationStatus(UUID id){Objects.requireNonNull(id);return authority.execute(Set.of("generate"),context->{var state=generations.lock(id);if(state.actor()!=context.actor||!state.scope().equals(context.platformScope?"PLATFORM":"TENANT")||!Objects.equals(state.scopeId(),context.tenant)||state.status().equals("PREPARING"))throw new AccessDeniedException("Exact original generation receipt owner required");var definition=state.plan().definition(0);var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(context.platformScope?"PLATFORM":context.tenant.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("revision"))),new PolicyModel.Text("0"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedRevision"))),new PolicyModel.Text("1"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("beforeHash"))),new PolicyModel.Text("ABSENT"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("afterHash"))),new PolicyModel.Text(rows.definitionHash(definition)));for(String key:List.of("departmentId","productCode","status"))if(definition.values().get(key)!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(definition.values().get(key).toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("billable"))),new PolicyModel.Flag((Boolean)definition.values().get("billable")));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("selectedCount"))),new PolicyModel.IntegerValue(state.plan().expectedRows()));context.decide("generate",id.toString(),facts);return generations.diagnosticReceipt(state);});}
}
