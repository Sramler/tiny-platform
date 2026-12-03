package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

class CarrierParentRulesTest {
    private final CarrierTransaction.Context context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L,null,
        com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,false,"edit",null,null,null,null,null,null);
    private Map<String,Object> definition(String kind) {
        var value=new HashMap<String,Object>();
        value.put("id","10");value.put("presentationKind",kind);value.put("parentMenuId","295");
        value.put("pagePath","/platform/users");return value;
    }
    @Test void pageAcceptsDirectTabOrButtonAndTabAcceptsButton() {
        var jdbc=new ParentJdbc();
        assertDoesNotThrow(()->PbacCarrierAdministration.validateParent(jdbc,context,definition("TAB")));
        assertDoesNotThrow(()->PbacCarrierAdministration.validateParent(jdbc,context,definition("UI_ACTION")));
        var button=definition("UI_ACTION");button.put("parentUiActionId","42");
        assertDoesNotThrow(()->PbacCarrierAdministration.validateParent(jdbc,context,button));
    }
    @Test void rejectsButtonParentNestedTabAndMismatchedOwner() {
        var jdbc=new ParentJdbc();var button=definition("UI_ACTION");button.put("parentUiActionId","42");
        jdbc.parentKind="UI_ACTION";
        assertThrows(IllegalArgumentException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,button));
        jdbc.parentKind="TAB";jdbc.parentOwner=999L;
        assertThrows(AccessDeniedException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,button));
        var tab=definition("TAB");tab.put("parentUiActionId","42");
        assertThrows(IllegalArgumentException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,tab));
        tab.remove("parentUiActionId");tab.remove("parentMenuId");
        assertThrows(IllegalArgumentException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,tab));
    }
    @Test void rejectsConvertingParentTabToButtonAndMovingAwayFromChildren() {
        var jdbc=new ParentJdbc();jdbc.children=true;
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,definition("UI_ACTION")));
        jdbc.childOwner=999L;
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,definition("TAB")));
    }
    @Test void rejectsOwnerlessButtonBeforeAnyParentLookup() {
        var button=definition("UI_ACTION");button.remove("parentMenuId");
        assertThrows(IllegalArgumentException.class,()->PbacCarrierAdministration.validateParent(new ParentJdbc(),context,button));
    }
    @Test void rejectsButtonsAndTabsOwnedByAReferencedContentEntry() {
        var jdbc=new ParentJdbc();jdbc.contentSource=42L;
        for(String kind:List.of("UI_ACTION","TAB"))
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->PbacCarrierAdministration.validateParent(jdbc,context,definition(kind)));
    }
    private static final class ParentJdbc extends JdbcTemplate {
        Long contentSource;String parentKind="TAB";long parentOwner=295L,childOwner=295L;boolean children;
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            if(sql.contains("FROM menu"))return List.of(contentSource==null?Map.of("path","/platform/users"):Map.of("path","/platform/users","content_page_id",contentSource));
            if(sql.contains("WHERE id=?"))return List.of(Map.of("parent_menu_id",parentOwner,"page_path","/platform/users","presentation_kind",parentKind));
            return children?List.of(Map.of("parent_menu_id",childOwner,"page_path","/platform/users","presentation_kind","UI_ACTION")):List.of();
        }
    }
}
