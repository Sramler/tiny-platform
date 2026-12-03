package com.tiny.platform.accesscontrol.adapter.web.pbac;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
class MenuHttpBindingTest {
    @Test void mapsManagementAndIndependentNavigationWithoutAliases() {
        String[][] routes={{"GET","","carrier.list"},{"POST","","carrier.create"},
            {"GET","/tree/all","carrier.tree-all"},{"GET","/parent/1","carrier.parent"},
            {"GET","/check-name","carrier.check-name"},{"GET","/check-url","carrier.check-url"},
            {"PUT","/1","carrier.update"},{"DELETE","/1","carrier.delete"},
            {"POST","/batch/delete","carrier.batch-delete"},{"PUT","/1/sort","carrier.sort"},
            {"GET","/1/requirements","requirement.read"},{"PUT","/1/requirements","requirement.change"}};
        for(var route:routes)assertEquals("menu."+route[2],com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest(route[0],"/sys/menus"+route[1])).orElseThrow().executionPoint());
        for(String path:java.util.List.of("/0","/01","/-1","/9223372036854775808","/1/","/1/requirements/","/1/sort/"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("PUT","/sys/menus"+path)).isEmpty());
        assertEquals("menu.navigation.tree",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("GET","/sys/menus/tree")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("GET","/sys/resources/menus")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(new MockHttpServletRequest("POST","/sys/menus/1/requirements")).isEmpty());
    }
}
