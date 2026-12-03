package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuPageContentReferencesTest {
    @Test void preservesOmittedBindingAndChecksOriginalTargetOnReplaceOrRemove() {
        assertEquals(42L, MenuPageContentReferences.desiredSource(42L, tab(null,null,null,"")));
        assertEquals(43L, MenuPageContentReferences.desiredSource(42L, tab("PAGE",43L,42L,"")));
        assertNull(MenuPageContentReferences.desiredSource(42L, tab("OWN",null,42L,"")));
        assertThrows(ResponseStatusException.class, () -> MenuPageContentReferences.desiredSource(43L,tab("OWN",null,42L,"")));
        assertThrows(ResponseStatusException.class, () -> MenuPageContentReferences.desiredSource(42L,tab(null,null,null,"/other.vue")));
        assertThrows(IllegalArgumentException.class, () -> tab("PAGE",43L,42L,"/other.vue"));
        assertThrows(IllegalArgumentException.class, () -> tab(null,43L,null,""));
    }

    @Test void referencePathsHaveStableLiteralRouteSegments() {
        for (String path : List.of("/host/:id", "/host/(.*)", "/host/%2f", "/host/..", "/host/./tab", "/host//tab", "/host/tab/", "/系统/角色")) {
            assertThrows(IllegalArgumentException.class, () -> MenuPageContentReferences.desiredSource(null, tabAt(path)));
        }
        assertEquals(43L, MenuPageContentReferences.desiredSource(null, tabAt("/system/role~archive_1.2-3")));
    }

    private static MenuCommands.Definition tabAt(String path) {
        return new MenuCommands.Definition("test-tab","Test",path,null,false,0,"","",false,false,1,9L,true,"TAB","PAGE",43L,null);
    }

    @Test void acceptsOnlyAdaptedIndependentPagesInTheSameScope() {
        var role = page(1L,"/system/role","/views/role/role.vue",true);
        var menu = page(null,"/system/menu","/views/menu/Menu.vue",true);
        assertDoesNotThrow(() -> MenuPageContentReferences.verifySource(role,1L,17L,9L));
        assertDoesNotThrow(() -> MenuPageContentReferences.verifySource(menu,null,17L,9L));
        assertThrows(AccessDeniedException.class, () -> MenuPageContentReferences.verifySource(role,2L,17L,9L));
        assertThrows(AccessDeniedException.class, () -> MenuPageContentReferences.verifySource(menu,1L,17L,9L));
        assertThrows(ResponseStatusException.class, () -> MenuPageContentReferences.verifySource(role,1L,role.id(),9L));
        assertThrows(ResponseStatusException.class, () -> MenuPageContentReferences.verifySource(role,1L,17L,role.id()));
        assertFalse(MenuPageContentReferences.reusable(page(null,"/system/role","/views/menu/Menu.vue",true)));
        assertFalse(MenuPageContentReferences.reusable(page(null,"/unadapted","/views/role/role.vue",true)));
        assertFalse(MenuPageContentReferences.reusable(page(null,"/system/role","/views/role/role.vue",false)));
        assertFalse(MenuPageContentReferences.reusable(role.withPageContent(MenuView.PageLink.unavailable(),false,null)));
    }

    @Test void protectsIncomingReferencesAndBuiltInProductRoutesWhileAllowingCosmeticEdits() {
        var jdbc = mock(JdbcTemplate.class);
        var store = new MenuPageContentReferences(jdbc);
        var context = new MenuTransaction.Context(1L,null,"carrier","update",null,null,null,null,null,null,null);
        var before = Map.<String,Object>of("type",1,"presentation","PAGE","url","/system/role","enabled",true);
        var after = new HashMap<String,Object>(before);
        after.put("title","Updated title");
        after.put("redirect","");
        store.guardUpdate(context,42L,before,after,false);
        verifyNoInteractions(jdbc);
        assertDoesNotThrow(() -> MenuPageContentReferences.requireOwnContent(before));
        assertThrows(ResponseStatusException.class, () -> MenuPageContentReferences.requireOwnContent(Map.of("contentPageId",42L)));
        when(jdbc.queryForList(contains("content_page_id"),eq(42L))).thenReturn(List.of(Map.of("id",99L)));
        after.put("enabled",false);
        assertThrows(ResponseStatusException.class, () -> store.guardUpdate(context,42L,before,after,false));
        when(jdbc.queryForList(contains("menu_function_module_binding"),eq("PLATFORM"),eq("/system/role")))
            .thenReturn(List.of(Map.of("module_code","reserved-module")));
        assertThrows(ResponseStatusException.class, () -> store.guardUpdate(context,42L,before,before,true));
    }

    private static MenuCommands.Definition tab(String source,Long target,Long expected,String component) {
        return new MenuCommands.Definition("test-tab","Test tab","/host/test",null,false,0,component,"",
            false,false,1,9L,true,"TAB",source,target,expected);
    }

    private static MenuView page(Long owner,String path,String component,boolean enabled) {
        return new MenuView(42L,owner,owner==null?"PLATFORM":"TENANT","test","Test",path,"",false,0,
            component,"",false,false,1,8L,enabled,null,true,List.of(),MenuView.ProjectionKind.MENU,"PAGE");
    }
}
