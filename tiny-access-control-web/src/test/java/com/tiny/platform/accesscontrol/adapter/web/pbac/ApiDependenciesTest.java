package com.tiny.platform.accesscontrol.adapter.web.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class ApiDependenciesTest {
    private static ApiDependencies.Link link(long id) {
        return new ApiDependencies.Link(id,com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.EXECUTE,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.INDEPENDENT_ACTION,"test:update");
    }
    @Test void rejectsMissingCoercedAndObsoleteJsonFields() {
        var mapper=new tools.jackson.databind.ObjectMapper();
        String link="{\"apiEndpointId\":1,\"purpose\":\"EXECUTE\",\"authorizationRelation\":\"INDEPENDENT_ACTION\",\"businessAction\":\"test:update\"}";
        String json="{\"expectedRevision\":\"0\",\"declared\":true,\"links\":["+link+"]}";
        assertEquals("test:update",mapper.readValue(json,ApiDependencies.Change.class).links().getFirst().businessAction());
        for(String bad:List.of(json.replace("\"declared\":true,",""),json.replace("\"declared\":true","\"declared\":\"true\""),
                json.replace("\"expectedRevision\":\"0\"","\"expectedRevision\":0"),json.replace("\"apiEndpointId\":1","\"apiEndpointId\":1.0"),
                json.replace("\"apiEndpointId\":1","\"apiEndpointId\":\"1\""),json.replace("\"purpose\":\"EXECUTE\",",""),
                json.replace("\"links\":["+link+"]","\"apiEndpointIds\":[1]"),
                json.replace("\"purpose\":\"EXECUTE\"","\"purpose\":\"EXECUTE\",\"skipAuthorization\":true"),
                json.replace("\"purpose\":\"EXECUTE\"","\"purpose\":\"EXECUTE\",\"permission\":\"allow-all\"")))
            assertThrows(RuntimeException.class,()->mapper.readValue(bad,ApiDependencies.Change.class));
    }

    @Test void missingAndExplicitlyEmptyAreDistinct() {
        assertFalse(new ApiDependencies.Change("0",false,List.of()).declared());
        assertTrue(new ApiDependencies.Change("0",true,List.of()).declared());
        assertThrows(IllegalArgumentException.class,()->new ApiDependencies.Change("0",false,List.of(link(1))));
    }
    @Test void commandSelectionRoundTripsWithoutAcceptingClientInventedPermissionFlags() {
        var mapper=new tools.jackson.databind.ObjectMapper();
        String json="{\"apiEndpointId\":1,\"purpose\":\"EXECUTE\",\"authorizationRelation\":\"CURRENT_ACTION\",\"businessAction\":\"test:resume\",\"executionPoint\":\"test.command.resume\"}";
        var link=mapper.readValue(json,ApiDependencies.Link.class);
        assertEquals("test.command.resume",link.executionPoint());
        assertEquals(link,mapper.readValue(mapper.writeValueAsString(link),ApiDependencies.Link.class));
        for(String value:List.of("1","true","\"\"","\" test.command.resume\""))
            assertThrows(RuntimeException.class,()->mapper.readValue(json.replace("\"test.command.resume\"",value),ApiDependencies.Link.class));
    }
    @Test void rejectsAmbiguousIdentityAndUnboundedOrDuplicateEdges() {
        for(String revision:List.of("-1","01","1.0",""))assertThrows(IllegalArgumentException.class,()->new ApiDependencies.Change(revision,true,List.of()));
        assertThrows(IllegalArgumentException.class,()->new ApiDependencies.Change("0",true,List.of(link(1),link(1))));
        assertThrows(IllegalArgumentException.class,()->new ApiDependencies.Change("0",true,List.of(link(0))));
        assertThrows(IllegalArgumentException.class,()->new ApiDependencies.Change("0",true,java.util.stream.LongStream.rangeClosed(1,101).mapToObj(ApiDependenciesTest::link).toList()));
    }
    @Test void reverseQueryAuditPointIsRegisteredToMenuReadOnly() {
        var registry=ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("menu.carrier.api-dependents","menu.carrier.batch-delete","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.create","menu.carrier.delete","menu.carrier.edit-read","menu.carrier.list","menu.carrier.parent","menu.carrier.sort","menu.carrier.tree-all","menu.carrier.update","menu.requirement.change","menu.requirement.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var operation=registry.requireExecutionPoint("menu.carrier.api-dependents");
        assertEquals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf(("carrier")) + "|" + String.valueOf(("read"))){case "navigation|read" -> Set.of("menu.navigation.structural","menu.navigation.tree"); case "requirement|change" -> Set.of("menu.requirement.change"); case "requirement|read" -> Set.of("menu.requirement.read"); case "carrier|read" -> Set.of("menu.carrier.api-dependents","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.list","menu.carrier.parent","menu.carrier.tree-all"); case "carrier|delete" -> Set.of("menu.carrier.batch-delete","menu.carrier.delete"); case "carrier|update" -> Set.of("menu.carrier.sort","menu.carrier.update"); case "carrier|create" -> Set.of("menu.carrier.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),operation.action());
        assertEquals((switch(("carrier")){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),operation.resourceType());
        assertThrows(IllegalArgumentException.class,()->registry.requireExecutionPoint("menu.carrier.api-dependents-write"));
    }
    @Test void reverseRouteUsesEndpointListAndRejectsNonCanonicalIdsAndWrites() {
        assertEquals("api-endpoint.list",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest("GET","/sys/api-endpoints/9/dependents")).orElseThrow().executionPoint());
        for(String path:List.of("/sys/api-endpoints/0/dependents","/sys/api-endpoints/09/dependents","/sys/api-endpoints/9/dependents/","/sys/ui-actions/9/dependents"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        for(String method:List.of("POST","PUT","DELETE"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest(method,"/sys/api-endpoints/9/dependents")).isEmpty());
    }
    @Test void independentOwnerRoutesUseExistingOwnerActionsOnly() {
        assertEquals("menu.carrier.list", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("GET","/sys/menus/9/api-dependencies")).orElseThrow().executionPoint());
        assertEquals("menu.carrier.update", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("PUT","/sys/menus/9/api-dependencies")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest("GET","/sys/ui-actions/9/api-dependencies")).isPresent());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest("PUT","/sys/ui-actions/9/api-dependencies")).isPresent());
        for(String path:List.of("/sys/api-endpoints/9/api-dependencies","/sys/ui-actions/09/api-dependencies","/sys/ui-actions/9/api-dependencies/"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("POST","/sys/menus/9/api-dependencies")).isEmpty());
    }
}
