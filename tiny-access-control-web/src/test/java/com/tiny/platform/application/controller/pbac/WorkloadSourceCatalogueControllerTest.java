package com.tiny.platform.application.controller.pbac;

import com.tiny.platform.accesscontrol.adapter.web.api.WorkloadSourceUseCase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WorkloadSourceCatalogueControllerTest {
    @Test void passesExplicitPlatformAndTenantScopeToFinalUseCase() throws Exception {
        var service=mock(WorkloadSourceUseCase.class);
        when(service.workloads(any())).thenReturn(new WorkloadSourceUseCase.Catalogue(List.of(),List.of()));
        var mvc=MockMvcBuilders.standaloneSetup(new WorkloadSourceController(service)).build();
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","PLATFORM")).andExpect(status().isOk());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","TENANT").param("targetScopeId","7")).andExpect(status().isOk());
        verify(service).workloads(new WorkloadSourceUseCase.CatalogueScope("PLATFORM",null));
        verify(service).workloads(new WorkloadSourceUseCase.CatalogueScope("TENANT",7L));
    }
    @Test void rejectsMissingOrMalformedScopeBeforeCallingUseCase() throws Exception {
        var service=mock(WorkloadSourceUseCase.class);
        var mvc=MockMvcBuilders.standaloneSetup(new WorkloadSourceController(service)).build();
        mvc.perform(get("/platform/workload-sources/workloads")).andExpect(status().isBadRequest());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","platform")).andExpect(status().isBadRequest());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","PLATFORM").param("targetScopeId","7")).andExpect(status().isBadRequest());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","TENANT")).andExpect(status().isBadRequest());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","TENANT").param("targetScopeId","0")).andExpect(status().isBadRequest());
        mvc.perform(get("/platform/workload-sources/workloads").param("targetScopeType","TENANT").param("targetScopeId","invalid")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
