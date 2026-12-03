package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadGovernanceCanonicalRepairMigrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private Map<PolicyModel.Attribute,AttributeSchema.Type> facts(){var m=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();m.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT);for(String n:List.of("id","principalId","generation","targetAction","targetResourceType","targetScopeType","targetScopeId"))m.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,n),n.equals("generation")?AttributeSchema.Type.INTEGER:AttributeSchema.Type.TEXT);return m;}
    private String incomplete(){return JSON.writeValueAsString(facts().entrySet().stream().map(e->Map.of("namespace",e.getKey().namespace().name(),"name",e.getKey().name(),"type",e.getValue().name())).toList());}
    private Map<String,Object> row(String action,String attributes,long revision){var m=new LinkedHashMap<String,Object>();m.put("action",action);m.put("resource_type","workload-source");m.put("attribute_document",attributes);m.put("tenant_template_allowed",false);m.put("revision",revision);m.put("field_capabilities_document",null);return m;}
    @Test void reproducesOmittedTrustedFactsAndUsesRuntimeCanonicalizer(){
        var actual=new AttributeSchema(facts());assertEquals(8+TrustedRiskAttributes.TYPES.size(),actual.attributes().size());
        String before=SchedulingResultDiscardConfigurationMigration.digest(List.of(row("test",incomplete(),1)),List.of(),1);
        String after=SchedulingResultDiscardConfigurationMigration.digest(List.of(row("test",JdbcOperationConfiguration.attributes(actual),1)),List.of(),1);
        assertNotEquals(before,after);
        assertEquals(actual.attributes().size(),JSON.readTree(JdbcOperationConfiguration.attributes(actual)).size());
    }
    @Test void onlyExactFourAdditionsMayBeRepairedAndExistingDriftIsRejected(){
        var old=row("existing",JdbcOperationConfiguration.attributes(new AttributeSchema(Map.of())),1);
        var oldBinding=new LinkedHashMap<String,Object>(Map.of("execution_point","existing.read","action","existing","revision",1));
        String baseline=SchedulingResultDiscardConfigurationMigration.digest(List.of(old),List.of(oldBinding),1);
        var defs=new ArrayList<Map<String,Object>>();var binds=new ArrayList<Map<String,Object>>();defs.add(old);binds.add(oldBinding);
        for(String op:WorkloadGovernanceConfigurationMigration.OPERATIONS){defs.add(row(WorkloadGovernanceConfigurationMigration.PREFIX+op,incomplete(),2));binds.add(new LinkedHashMap<>(Map.of("execution_point","workload-source."+op,"action",WorkloadGovernanceConfigurationMigration.PREFIX+op,"revision",2)));}
        assertDoesNotThrow(()->WorkloadGovernanceCanonicalRepairMigration.verifyExactAddition(defs,binds,1,baseline));
        old.put("resource_type","changed");assertThrows(IllegalStateException.class,()->WorkloadGovernanceCanonicalRepairMigration.verifyExactAddition(defs,binds,1,baseline));old.put("resource_type","workload-source");
        defs.getLast().put("attribute_document",JdbcOperationConfiguration.attributes(new AttributeSchema(facts())));
        assertThrows(IllegalStateException.class,()->WorkloadGovernanceCanonicalRepairMigration.verifyExactAddition(defs,binds,1,baseline));
    }
}
