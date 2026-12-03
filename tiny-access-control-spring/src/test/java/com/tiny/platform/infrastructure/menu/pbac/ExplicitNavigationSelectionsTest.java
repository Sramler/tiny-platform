package com.tiny.platform.infrastructure.menu.pbac;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ExplicitNavigationSelectionsTest {
    @Test void childNeverSynthesizesUnselectedAncestor(){var parents=new HashMap<Long,Long>();parents.put(1L,null);parents.put(2L,1L);assertFalse(ExplicitNavigationSelections.menuChainSelected(2,parents,Set.of("MENU:2")));assertTrue(ExplicitNavigationSelections.menuChainSelected(2,parents,Set.of("MENU:1","MENU:2")));assertFalse(ExplicitNavigationSelections.menuChainSelected(2,parents,Set.of("MENU:1")));}
    @Test void missingCatalogParentAndCycleFailClosed(){assertFalse(ExplicitNavigationSelections.menuChainSelected(2,Map.of(2L,1L),Set.of("MENU:1","MENU:2")));assertFalse(ExplicitNavigationSelections.menuChainSelected(2,Map.of(1L,2L,2L,1L),Set.of("MENU:1","MENU:2")));}
}
