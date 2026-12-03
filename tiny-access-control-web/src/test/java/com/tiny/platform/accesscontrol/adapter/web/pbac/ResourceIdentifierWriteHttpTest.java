package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.application.controller.menu.MenuController;
import com.tiny.platform.application.controller.resource.*;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real controller deserialization rejects invalid definitions before an application mutation. */
class ResourceIdentifierWriteHttpTest {
    @Test void createAndEditRejectMixedIdentifiersForEveryCarrierType() throws Exception {
        var menus=mock(PbacMenuAdministration.class);var carriers=mock(PbacCarrierAdministration.class);
        var mvc=MockMvcBuilders.standaloneSetup(new MenuController(menus,null),new UiActionController(carriers),new ApiEndpointController(carriers,menus,com.tiny.platform.testsupport.OperationConfigurationFixture.load())).build();
        for(int type:new int[]{0,1}){
            String json="{\"definition\":{\"name\":\"mixed.Name\",\"title\":\"名称\",\"url\":\"/example\",\"showIcon\":true,\"sort\":0,\"hidden\":false,\"keepAlive\":false,\"type\":"+type+",\"enabled\":true}}";
            mvc.perform(post("/sys/menus").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isBadRequest());
            mvc.perform(put("/sys/menus/7").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isBadRequest());
        }
        for(String kind:new String[]{"TAB","UI_ACTION"})for(String invalid:new String[]{"\"name\":\"bad.name\",\"actionKey\":\"create\"","\"name\":\"canonical\",\"actionKey\":\"bad_Key\""}){
            String json="{"+invalid+",\"title\":\"名称\",\"pagePath\":\"/example\",\"presentationKind\":\""+kind+"\",\"parentMenuId\":1,\"sort\":0,\"enabled\":true}";
            mvc.perform(post("/sys/ui-actions").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isBadRequest());
            mvc.perform(put("/sys/ui-actions/7").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isBadRequest());
        }
        String api="{\"name\":\"bad--name\",\"title\":\"名称\",\"uri\":\"/example/{id}\",\"method\":\"GET\",\"enabled\":true}";
        mvc.perform(post("/sys/api-endpoints").contentType(MediaType.APPLICATION_JSON).content(api)).andExpect(status().isBadRequest());
        mvc.perform(put("/sys/api-endpoints/7").contentType(MediaType.APPLICATION_JSON).content(api)).andExpect(status().isBadRequest());
        verifyNoInteractions(menus,carriers);
    }
}
