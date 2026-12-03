package com.tiny.platform.application.controller.menu;
import com.tiny.platform.application.controller.menu.runtime.*;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MenuControllerTest {
    @Test void preservesFinalPepDenialAndDoesNotCacheMutationResponses() {
        var service=mock(PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var runtime=mock(MenuRuntimeTreeService.class);var controller=new MenuController(service,runtime);
        controller.deleteMenu(1);doThrow(new org.springframework.security.access.AccessDeniedException("revoked")).when(service).delete(1);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.deleteMenu(1));verify(service,times(2)).delete(1);
        verifyNoInteractions(runtime);
    }
    @Test void completeRequirementsAreSeparateFromMenuDefinition() {
        var service=mock(PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var controller=new MenuController(service,mock(MenuRuntimeTreeService.class));
        var requirements=new ResourceRequirements("0",List.of(new ResourceRequirements.Requirement(8,0,false)));
        var view=new RequirementsView("0",List.of(new RequirementsView.Value(8,0,false,"access:menu:read","Read menu")));
        when(service.requirements(1)).thenReturn(view);assertSame(view,controller.requirements(1).getBody());
        controller.requirements(1,requirements);verify(service).requirements(1,requirements);verify(service,never()).update(anyLong(),any());
    }
    @Test void runtimeUsesRequiredRuntimeServiceAndPreservesConditionalHeaders() {
        var service=mock(PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var runtime=mock(MenuRuntimeTreeService.class);var controller=new MenuController(service,runtime);
        when(runtime.loadRuntimeTree(null,"etag")).thenReturn(new MenuRuntimeTreeSnapshot(List.of(),"\"etag\"","menu-v1","perm-v1","key",true,false));
        var response=controller.getMenuTree("etag",null);assertEquals(304,response.getStatusCode().value());assertEquals("menu-v1",response.getHeaders().getFirst("X-Menu-Config-Version"));verifyNoInteractions(service);
    }
}
