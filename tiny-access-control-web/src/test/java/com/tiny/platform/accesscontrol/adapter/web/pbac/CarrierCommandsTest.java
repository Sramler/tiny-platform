package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
class CarrierCommandsTest {
    @Test void boundedAssociationSearchDoesNotRelaxCanonicalIdentifiers(){
        var query=new CarrierCommands.Query(null,null,50,0,null,"用户 /sys/users","PATCH");
        assertEquals("用户 /sys/users",query.keyword());assertEquals("PATCH",query.method());
        assertThrows(IllegalArgumentException.class,()->new CarrierCommands.Query(null,null,50,0,null," ",null));
        assertThrows(IllegalArgumentException.class,()->new CarrierCommands.Query(null,null,50,0,null,"x".repeat(201),null));
        assertThrows(IllegalArgumentException.class,()->new CarrierCommands.Query(null,null,50,0,null,null,"get"));
    }
    @Test void definitionCommandsRejectBusinessRequirementsIncludingNull() {
        var mapper=new ObjectMapper();
        String api="""
            {"name":"test","title":"Test","uri":"/sys/test","method":"GET","enabled":true}
            """.trim();
        String button="""
            {"name":"edit","title":"Edit","actionKey":"edit","pagePath":"/page","presentationKind":"UI_ACTION","parentMenuId":1,"parentUiActionId":null,"sort":0,"enabled":true}
            """.trim();
        for(String value:java.util.List.of("null","{\"expectedRevision\":\"0\",\"values\":[]}")) {
            assertThrows(RuntimeException.class,()->mapper.readValue(api.substring(0,api.length()-1)+",\"requirements\":"+value+"}",CarrierCommands.ApiEndpoint.class));
            assertThrows(RuntimeException.class,()->mapper.readValue(button.substring(0,button.length()-1)+",\"requirements\":"+value+"}",CarrierCommands.UiAction.class));
        }
        assertEquals("test",mapper.readValue(api,CarrierCommands.ApiEndpoint.class).name());
        assertEquals("edit",mapper.readValue(button,CarrierCommands.UiAction.class).name());
    }

    @Test void listQueryPageFilterIsOptionalButWritesStillRequireOwner() {
        var query=new CarrierCommands.Query(null,null,null,null,null);
        assertNull(query.parentMenuId());assertEquals(50,query.limit());assertEquals(0,query.offset());
        assertEquals(7L,new CarrierCommands.Query(null,null,20,20,7L).parentMenuId());
        for(long id:java.util.List.of(0L,-1L))assertThrows(IllegalArgumentException.class,()->new CarrierCommands.Query(null,null,20,0,id));
        assertThrows(IllegalArgumentException.class,()->new CarrierCommands.UiAction("button","按钮","create","/page","UI_ACTION",null,null,0,true));
    }
    @Test void rejectsOwnerAndPermissionInjectionAndCoercion(){
        var mapper=new ObjectMapper();
        String valid="{\"name\":\"test\",\"title\":\"Test\",\"uri\":\"/sys/test/{id}\",\"method\":\"GET\",\"enabled\":true}";
        assertEquals("/sys/test/{id}",mapper.readValue(valid,CarrierCommands.ApiEndpoint.class).uri());
        for(String field:java.util.List.of("id","tenantId","requiredPermissionId","permission"))assertThrows(Exception.class,()->mapper.readValue(valid.substring(0,valid.length()-1)+",\""+field+"\":1}",CarrierCommands.ApiEndpoint.class));
        assertThrows(Exception.class,()->mapper.readValue(valid.replace("true","\"true\""),CarrierCommands.ApiEndpoint.class));
    }
    @Test void rejectsAmbiguousPathsAndImplicitRequirementValues(){
        for(String uri:java.util.List.of("//host/path","/sys/**","/sys/{id:.*}","/sys/%2f","/sys/../x"))assertThrows(IllegalArgumentException.class,()->new CarrierCommands.ApiEndpoint("test","Test",uri,"GET",true));
        assertThrows(Exception.class,()->new ObjectMapper().readValue("{\"requiredPermissionId\":1,\"group\":0}",ResourceRequirements.Requirement.class));
        assertThrows(IllegalArgumentException.class,()->new ResourceRequirements("0",java.util.List.of(new ResourceRequirements.Requirement(1,0,false),new ResourceRequirements.Requirement(1,0,true))));
    }
    @Test void everyUiResourceRequiresAnOwningPageAndCannotDeclareItsOwnRoute() {
        for(String kind:java.util.List.of("TAB","UI_ACTION")) {
            assertThrows(IllegalArgumentException.class,()->new CarrierCommands.UiAction("test","测试","test","/page",kind,null,null,0,true));
            var command=new CarrierCommands.UiAction("test","测试","test","/page",kind,1L,null,0,true);
            assertEquals("/page",command.pagePath());
        }
        assertThrows(Exception.class,()->new ObjectMapper().readValue("{\"name\":\"tab\",\"title\":\"页签\",\"actionKey\":\"tab\",\"pagePath\":\"/page\",\"presentationKind\":\"TAB\",\"parentMenuId\":1,\"parentUiActionId\":null,\"sort\":0,\"enabled\":true,\"url\":\"/child\"}",CarrierCommands.UiAction.class));
    }
    @Test void nestedActionParentIsExplicitAndRequiresItsPageOwner(){
        var mapper=new ObjectMapper();
        String value="""
            {"name":"view","title":"查看","actionKey":"view","pagePath":"/platform/users", "parentMenuId":295,
             "parentUiActionId":42,"presentationKind":"UI_ACTION","sort":1,"enabled":true}
            """;
        var command=mapper.readValue(value,CarrierCommands.UiAction.class);
        assertEquals(42L,command.parentUiActionId());
        assertEquals(295L,command.parentMenuId());
        assertEquals(command,mapper.readValue(mapper.writeValueAsString(command),CarrierCommands.UiAction.class));
        assertThrows(Exception.class,()->mapper.readValue(value.replace("295","null"),CarrierCommands.UiAction.class));
        assertThrows(Exception.class,()->mapper.readValue(value.replace("42","0"),CarrierCommands.UiAction.class));
        assertThrows(Exception.class,()->mapper.readValue(value.replace("42","\"42\""),CarrierCommands.UiAction.class));
        assertNull(mapper.readValue(value.replace("42","null"),CarrierCommands.UiAction.class).parentUiActionId());
        assertThrows(Exception.class,()->mapper.readValue(value.replace("UI_ACTION","TAB"),CarrierCommands.UiAction.class));
        assertEquals("TAB",mapper.readValue(value.replace("UI_ACTION","TAB").replace("42","null"),CarrierCommands.UiAction.class).presentationKind());
        assertThrows(Exception.class,()->mapper.readValue(value.replace("UI_ACTION","UNKNOWN"),CarrierCommands.UiAction.class));
    }
    @Test void fixedPrerequisitesAreExplicitBoundedAndCannotChooseAnAlternativeOrNegation() {
        String fixed="{\"kind\":\"constant\",\"value\":false}";
        var value=new ResourceRequirements.Requirement(7,1,false,fixed);
        assertEquals(fixed,new ResourceRequirements("0",java.util.List.of(value)).values().getFirst().fixedGrantCondition());
        assertThrows(IllegalArgumentException.class,()->new ResourceRequirements.Requirement(7,1,true,fixed));
        assertThrows(IllegalArgumentException.class,()->new ResourceRequirements.Requirement(7,1,false," "));
        assertThrows(IllegalArgumentException.class,()->new ResourceRequirements("0",java.util.List.of(value,new ResourceRequirements.Requirement(8,2,false))));
        assertThrows(Exception.class,()->new ObjectMapper().readValue("{\"requiredPermissionId\":7,\"group\":1,\"negated\":false,\"fixedGrantCondition\":true}",ResourceRequirements.Requirement.class));
    }
}
