package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CarrierRowsPresentationTest {
    @Test void tabPresentationAndParentNamespaceSurviveReadProjection() {
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L, null, com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,
                false, "list", null, null, null, null, null, null);
        var row = new HashMap<String,Object>(Map.of("id", 5752L, "resource_level", "PLATFORM",
                "presentation_kind", "TAB", "enabled", true, "parent_menu_id", 295L,
                "action_key", "list", "page_path", "/platform/users", "sort", 1));
        var view = CarrierRows.view(context, CarrierRows.facts(context, row));
        assertEquals("TAB", view.presentationKind());
        assertEquals(295L, view.parentMenuId());
        assertNull(view.parentUiActionId());
        row.put("presentation_kind", "UI_ACTION");
        row.put("parent_ui_action_id", 5752L);
        var button = CarrierRows.view(context, CarrierRows.facts(context, row));
        assertEquals("UI_ACTION", button.presentationKind());
        assertEquals(5752L, button.parentUiActionId());
    }

    @Test void presentationKindHasAnExplicitWriteColumnAndIsAbsentForApi() {
        assertTrue(CarrierRows.columns(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION).containsValue("presentation_kind"));
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L, null, com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,
                false, "list", null, null, null, null, null, null);
        var row = Map.<String,Object>of("id", 1L, "resource_level", "PLATFORM", "enabled", true,
                "uri", "/platform/users", "method", "GET");
        assertNull(CarrierRows.view(context, CarrierRows.facts(context, row)).presentationKind());
    }
}
