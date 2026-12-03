package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage;
import com.tiny.platform.application.controller.resource.ApiEndpointController;
import com.tiny.platform.application.controller.resource.UiActionController;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CarrierPaginationHttpTest {
    @Test void referenceFiltersBindToExistingUiActionListAndComposeWithIdentifier() throws Exception {
        var service = mock(PbacCarrierAdministration.class);
        when(service.page(eq(CarrierKind.UI_ACTION),any())).thenReturn(new CarrierPage(List.of(),0));
        when(service.findUiActions(any(),anyString(),eq(true))).thenReturn(new CarrierPage(List.of(),0));
        var mvc = MockMvcBuilders.standaloneSetup(new UiActionController(service)).build();
        mvc.perform(get("/sys/ui-actions").param("referenceSourceId","7").param("paged","true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        verify(service).page(eq(CarrierKind.UI_ACTION),argThat(q->Long.valueOf(7).equals(q.referenceSourceId()) && q.referenceTargetId()==null));
        mvc.perform(get("/sys/ui-actions").param("referenceTargetId","9").param("identifier","example:action:submit").param("paged","true"))
            .andExpect(status().isOk());
        verify(service).findUiActions(argThat(q->q.referenceSourceId()==null && Long.valueOf(9).equals(q.referenceTargetId())),
            eq("example:action:submit"),eq(true));
        assertThrows(IllegalArgumentException.class,() -> new CarrierCommands.Query(null,null,20,0,null,null,null,7L,9L));
        assertThrows(IllegalArgumentException.class,() -> new CarrierCommands.Query(null,null,20,0,null,null,null,-1L,null));
    }
    @Test void uiActionIdentifierFiltersBothWireShapesAndLeavesEndpointNameSearchAlone() throws Exception {
        var service=mock(PbacCarrierAdministration.class);
        String code="platform:role:approval:submit";
        when(service.findUiActions(any(),eq(code),anyBoolean())).thenReturn(new CarrierPage(List.of(),2));
        when(service.page(eq(CarrierKind.API_ENDPOINT),any())).thenReturn(new CarrierPage(List.of(),1));
        var mvc=MockMvcBuilders.standaloneSetup(new UiActionController(service),new ApiEndpointController(service,
            mock(PbacMenuAdministration.class),com.tiny.platform.testsupport.OperationConfigurationFixture.load())).build();
        mvc.perform(get("/sys/ui-actions").param("identifier",code).param("paged","true").param("enabled","true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(get("/sys/ui-actions").param("identifier",code))
            .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/sys/api-endpoints").param("identifier",code).param("name","api-name").param("paged","true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        verify(service).findUiActions(argThat(q->Boolean.TRUE.equals(q.enabled())),eq(code),eq(true));
        verify(service).findUiActions(any(),eq(code),eq(false));
        verify(service).page(eq(CarrierKind.API_ENDPOINT),argThat(q->"api-name".equals(q.name())));
    }
    @Test void bothCarrierListsExposePagedResultsWithoutBreakingArrayConsumers() throws Exception {
        var service=mock(PbacCarrierAdministration.class);
        when(service.page(any(),any())).thenReturn(new CarrierPage(List.of(),43));
        when(service.list(any(),any())).thenReturn(List.of());
        var mvc=MockMvcBuilders.standaloneSetup(new UiActionController(service),new ApiEndpointController(service,mock(PbacMenuAdministration.class),com.tiny.platform.testsupport.OperationConfigurationFixture.load())).build();
        for(var root:List.of("/sys/ui-actions","/sys/api-endpoints")){
            mvc.perform(get(root).param("paged","true").param("limit","20").param("offset","20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isArray()).andExpect(jsonPath("$.totalElements").value(43));
            mvc.perform(get(root)).andExpect(status().isOk()).andExpect(content().json("[]"));
        }
        verify(service).page(eq(CarrierKind.UI_ACTION),argThat(q->q.limit()==20&&q.offset()==20));
        verify(service).page(eq(CarrierKind.API_ENDPOINT),argThat(q->q.limit()==20&&q.offset()==20));
    }
}
