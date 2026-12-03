package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Forward recovery of the exact 521 omission; unrelated configuration drift is never re-signed. */
public final class WorkloadGovernanceCanonicalRepairMigration implements CustomTaskChange {
    static final String ID="522-workload-governance-canonical-repair";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Override public void execute(Database database)throws CustomChangeException {
        try{var connection=((JdbcConnection)database.getConnection()).getUnderlyingConnection();require(!connection.getAutoCommit(),"Transactional recovery required");repair(new JdbcTemplate(new SingleConnectionDataSource(connection,true)));}
        catch(Exception failure){throw new CustomChangeException("Exact 521 recovery refused",failure);}
    }
    static void repair(JdbcTemplate jdbc){
        jdbc.queryForMap("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE");
        var head=jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        var receipt=jdbc.queryForMap("SELECT document,document_sha256 FROM operation_configuration_migration_receipt WHERE migration_id=? FOR SHARE",WorkloadGovernanceConfigurationMigration.ID);
        String raw=receipt.get("document").toString();require(JdbcOperationConfiguration.sha(raw).equals(receipt.get("document_sha256")),"521 receipt integrity mismatch");
        var evidence=JSON.readTree(raw);long revision=evidence.path("afterRevision").asLong(),before=evidence.path("beforeHead").path("revision").asLong();
        require(((Number)head.get("revision")).longValue()==revision&&head.get("digest").equals(evidence.path("afterDigest").asText())&&revision==before+1,"521 current head mismatch");
        var definitions=jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE");
        var bindings=jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE");
        require(head.get("digest").equals(SchedulingResultDiscardConfigurationMigration.digest(definitions,bindings,revision)),"521 definitions drifted");
        verifyExactAddition(definitions,bindings,before,evidence.path("beforeHead").path("digest").asText());
        var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
        attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT);
        for(String name:List.of("id","principalId","generation","targetAction","targetResourceType","targetScopeType","targetScopeId"))attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,name),name.equals("generation")?AttributeSchema.Type.INTEGER:AttributeSchema.Type.TEXT);
        String canonical=JdbcOperationConfiguration.attributes(new AttributeSchema(attributes));
        for(String op:WorkloadGovernanceConfigurationMigration.OPERATIONS)require(jdbc.update("UPDATE operation_definition SET attribute_document=? WHERE action=? AND revision=?",canonical,WorkloadGovernanceConfigurationMigration.PREFIX+op,revision)==1,"Exact workload definition missing");
        long next=revision+1;jdbc.update("UPDATE operation_definition SET revision=?",next);jdbc.update("UPDATE operation_execution_binding SET revision=?",next);
        var afterDefinitions=jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE");var afterBindings=jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE");
        String digest=SchedulingResultDiscardConfigurationMigration.digest(afterDefinitions,afterBindings,next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",next,digest,revision,head.get("digest"))==1,"Configuration changed during recovery");
        String document=JSON.writeValueAsString(Map.of("sourceReceiptSha256",receipt.get("document_sha256"),"beforeHead",head,"afterRevision",next,"afterDigest",digest,"canonicalWorkloadAttributes",canonical,"grantsChanged",0,"sourcesChanged",0));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,document,JdbcOperationConfiguration.sha(document));
    }
    static void verifyExactAddition(List<Map<String,Object>> definitions,List<Map<String,Object>> bindings,long before,String beforeDigest){
        var oldDefinitions=new ArrayList<Map<String,Object>>();var oldBindings=new ArrayList<Map<String,Object>>();
        var expected=new HashSet<String>();for(String op:WorkloadGovernanceConfigurationMigration.OPERATIONS)expected.add(WorkloadGovernanceConfigurationMigration.PREFIX+op);
        var found=new HashSet<String>();var points=new HashSet<String>();
        for(var row:definitions){String action=row.get("action").toString();if(expected.contains(action)){
            require(found.add(action)&&"workload-source".equals(row.get("resource_type"))&&row.get("field_capabilities_document")==null&&!Boolean.TRUE.equals(row.get("tenant_template_allowed"))&&!(row.get("tenant_template_allowed") instanceof Number n&&n.intValue()!=0),"Unexpected workload definition");
            var actual=new TreeMap<String,String>();for(var a:JSON.readTree(row.get("attribute_document").toString()))require(actual.put(a.path("namespace").asText()+"."+a.path("name").asText(),a.path("type").asText())==null&&a.size()==3,"Invalid workload attribute");
            var required=new TreeMap<String,String>();required.put("SUBJECT.id","TEXT");for(String name:List.of("id","principalId","generation","targetAction","targetResourceType","targetScopeType","targetScopeId"))required.put("RESOURCE."+name,name.equals("generation")?"INTEGER":"TEXT");
            require(actual.equals(required),"Workload attributes differ from exact 521 omission");
        }else{var copy=new LinkedHashMap<>(row);copy.put("revision",before);oldDefinitions.add(copy);}}
        for(var row:bindings){String action=row.get("action").toString();if(expected.contains(action)){String point="workload-source."+action.substring(WorkloadGovernanceConfigurationMigration.PREFIX.length());require(point.equals(row.get("execution_point"))&&points.add(point),"Unexpected workload binding");}else{var copy=new LinkedHashMap<>(row);copy.put("revision",before);oldBindings.add(copy);}}
        require(found.equals(expected)&&points.size()==4,"Incomplete workload addition");
        require(beforeDigest.equals(SchedulingResultDiscardConfigurationMigration.digest(oldDefinitions,oldBindings,before)),"Pre-521 configuration changed");
    }
    private static void require(boolean valid,String message){if(!valid)throw new IllegalStateException(message);}
    @Override public String getConfirmationMessage(){return "Exact 521 trusted attribute omission repaired with immutable evidence";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
