package com.tiny.platform.infrastructure.auth.resource.pbac;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ExplicitUiActionChainTest {
    private Map<Long,Long> menus(){var result=new HashMap<Long,Long>();result.put(1L,null);result.put(2L,1L);return result;}
    private Map<Long,Long> actions(){var result=new HashMap<Long,Long>();result.put(2L,null);result.put(3L,2L);return result;}
    @Test void buttonRequiresExplicitTabAndMenuAncestors(){var owners=Map.of(2L,2L,3L,2L);assertFalse(PbacUiActionNavigation.actionChainSelected(3,actions(),owners,menus(),Set.of("MENU:1","MENU:2","UI_ACTION:3")));assertTrue(PbacUiActionNavigation.actionChainSelected(3,actions(),owners,menus(),Set.of("MENU:1","MENU:2","UI_ACTION:2","UI_ACTION:3")));}
    @Test void referenceOnlyProjectsExplicitButtonsFromItsOwnContentPage() {
        var owners = Map.of(2L,23L,3L,23L);
        var selected = Set.of("MENU:77","UI_ACTION:2","UI_ACTION:3");
        assertTrue(PbacUiActionNavigation.selectedActionChain(3,23L,actions(),owners,selected));
        assertFalse(PbacUiActionNavigation.selectedActionChain(3,24L,actions(),owners,selected));
        assertFalse(PbacUiActionNavigation.selectedActionChain(3,23L,actions(),owners,Set.of("MENU:77","UI_ACTION:3")));
    }
    @Test void deniedTabSuppressesItsButton(){assertFalse(PbacUiActionNavigation.parentActionsAllowed(3,actions(),Set.of(3L)));assertTrue(PbacUiActionNavigation.parentActionsAllowed(3,actions(),Set.of(2L,3L)));}
    @Test void orphanCrossPageAndCycleFailClosed(){var selected=Set.of("MENU:1","MENU:2","UI_ACTION:2","UI_ACTION:3");assertFalse(PbacUiActionNavigation.actionChainSelected(3,actions(),Map.of(2L,1L,3L,2L),menus(),selected));assertFalse(PbacUiActionNavigation.actionChainSelected(3,Map.of(3L,9L),Map.of(3L,2L),menus(),selected));assertFalse(PbacUiActionNavigation.actionChainSelected(3,Map.of(3L,2L,2L,3L),Map.of(2L,2L,3L,2L),menus(),selected));}
}
