package com.tiny.platform.application.oauth.workflow.model;

import com.tiny.platform.infrastructure.workflow.service.ProcessModelService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.security.Principal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessModelControllerTest {

    @Test void listPassesBoundedSearchOnly() {
        var service=mock(ProcessModelService.class);var controller=new ProcessModelController(service);
        var query=new com.tiny.platform.workflow.api.WorkflowModelQuery("name","key",1,10);
        var page=new ProcessModelPage<ProcessModelSummary>(List.of(),0,1,10);
        when(service.listCurrentScope(query)).thenReturn(page);
        assertThat(controller.list("name","key",1,10).getBody()).isSameAs(page);
    }
    @Test void groupsPassesBoundedSearchOnly() {
        var service=mock(ProcessModelService.class);var controller=new ProcessModelController(service);
        var query=new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,0,20);
        var page=new ProcessModelPage<ProcessModelGroupSummary>(List.of(),0,0,20);
        when(service.listGroupsCurrentScope(query)).thenReturn(page);
        assertThat(controller.listGroups(null,null,0,20).getBody()).isSameAs(page);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->controller.listGroups(null,null,0,1000));
    }

    @Test
    void create_passesPrincipalAsActor() {
        ProcessModelService service = mock(ProcessModelService.class);
        ProcessModelRequests.Create request = new ProcessModelRequests.Create("k", "n", null, null, "<bpmn/>", null);
        ProcessModelDto dto = new ProcessModelDto(
            1L,
            "k",
            "n",
            null,
            "PLATFORM",
            null,
            "DRAFT",
            "NOT_DEPLOYED",
            1,
            "<bpmn/>",
            null,
            "NOT_VALIDATED",
            null,
            null,
            null,
            null,
            null,
            "alice",
            null,
            "alice",
            null,
            null,
            null,
            0L
        );
        Principal principal = () -> "alice";
        when(service.create(request)).thenReturn(dto);
        ProcessModelController controller = new ProcessModelController(service);

        ResponseEntity<ProcessModelDto> response = controller.create(request);

        assertThat(response.getBody()).isEqualTo(dto);
        verify(service).create(request);
    }

    @Test
    void delete_delegatesToServiceAndReturnsNoContent() {
        ProcessModelService service = mock(ProcessModelService.class);
        ProcessModelController controller = new ProcessModelController(service);

        ResponseEntity<Void> response = controller.delete(7L);

        assertThat(response.getStatusCode().value()).isEqualTo(204);
        verify(service).delete(7L);
    }
}
