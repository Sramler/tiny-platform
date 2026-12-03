package com.tiny.platform.workforce.application.pbac;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class OrganizationAffiliationCommandTest {
    @Test void explicitNativeCommandRejectsAmbientFieldsAndHistoricalDefaults(){
        String id=UUID.randomUUID().toString();var body=new HashMap<String,Object>(Map.of("commandId",id,"expectedRevision","ABSENT","administrativePrimary",false,"status","ACTIVE"));
        assertEquals("ABSENT",OrganizationAffiliations.Command.parse(body).expectedRevision());
        body.put("tenantId","7");assertThrows(IllegalArgumentException.class,()->OrganizationAffiliations.Command.parse(body));
        body.remove("tenantId");body.remove("administrativePrimary");assertThrows(IllegalArgumentException.class,()->OrganizationAffiliations.Command.parse(body));
    }
    @Test void canonicalUuidRevisionAndPrimaryLifecycleAreMandatory(){
        assertThrows(IllegalArgumentException.class,()->OrganizationAffiliations.Command.parse(Map.of("commandId","1-1-1-1-1","expectedRevision","ABSENT","administrativePrimary",false,"status","ACTIVE")));
        assertThrows(IllegalArgumentException.class,()->new OrganizationAffiliations.Command(UUID.randomUUID(),"01",false,"ACTIVE"));
        assertThrows(IllegalArgumentException.class,()->new OrganizationAffiliations.Command(UUID.randomUUID(),"1",true,"INACTIVE"));
        assertThrows(IllegalArgumentException.class,()->new OrganizationAffiliations.Command(UUID.randomUUID(),"1",false,"LEFT"));
    }
}
