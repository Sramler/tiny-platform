package com.tiny.platform.accesscontrol.domain.navigation;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadDependency;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadPhase;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class RoleNavigationCatalogTest {
    @Test void accountWorkbenchRequiresAnExplicitRoleSelection() {
        var home=new RoleNavigationCatalog.Node("MENU:1",null,"工作台","MENU","/","",true,List.of());
        assertTrue(home.accountBaseline());
        assertDoesNotThrow(()->new RoleNavigationCatalog(List.of(home)).validateSelection(Set.of("MENU:1")));
        assertFalse(RoleNavigationCatalog.isAccountPage("/system/user","MENU",null));
    }
    private RoleNavigationCatalog.Node n(String key,String parent) {return new RoleNavigationCatalog.Node(key,parent,key,key.startsWith("UI_ACTION")?"UI_ACTION":"MENU","/page","view",true,List.of());}
    private RoleNavigationCatalog catalog(){return new RoleNavigationCatalog(List.of(n("MENU:1",null),n("MENU:2","MENU:1"),n("UI_ACTION:2","MENU:2")));}
    @Test void exceptionRoutesAreNotConfigurableGrants() {
        var root=new RoleNavigationCatalog.Node("MENU:9",null,"异常页","DIRECTORY","/exception","",true,List.of());
        var page=new RoleNavigationCatalog.Node("MENU:10","MENU:9","403","MENU","/exception/403","",true,List.of());
        var catalog=new RoleNavigationCatalog(List.of(root,page,n("MENU:1",null)));
        assertEquals(1,catalog.nodes().size());
        assertThrows(IllegalArgumentException.class,()->catalog.validateSelection(Set.of("MENU:9","MENU:10")));
    }
    @Test void childRequiresExplicitAncestorsAndNamespacesDoNotCollide(){assertThrows(IllegalArgumentException.class,()->catalog().validateSelection(Set.of("UI_ACTION:2")));assertDoesNotThrow(()->catalog().validateSelection(Set.of("MENU:1","MENU:2","UI_ACTION:2")));}
    @Test void selectingParentDoesNotGrantChildren(){assertEquals(Set.of("MENU:1"),catalog().applyDelta(Set.of(),Set.of("MENU:1"),Set.of()));}
    @Test void removingParentRequiresExplicitDescendantRemoval(){var all=Set.of("MENU:1","MENU:2","UI_ACTION:2");assertThrows(IllegalArgumentException.class,()->catalog().applyDelta(all,Set.of(),Set.of("MENU:2")));assertEquals(Set.of("MENU:1"),catalog().applyDelta(all,Set.of(),Set.of("MENU:2","UI_ACTION:2")));}
    @Test void rejectsCyclesMissingParentsAndUnknownKeys(){assertThrows(IllegalArgumentException.class,()->new RoleNavigationCatalog(List.of(n("MENU:1","MENU:2"),n("MENU:2","MENU:1"))));assertThrows(IllegalArgumentException.class,()->new RoleNavigationCatalog(List.of(n("MENU:1","MENU:2"))));assertThrows(IllegalArgumentException.class,()->catalog().validateSelection(Set.of("MENU:99")));}
    @Test void catalogHashStableAndIncludesRequirementNegation(){var base=n("MENU:1",null);var positive=new RoleNavigationCatalog.Node(base.key(),null,base.title(),base.kind(),base.path(),base.actionKey(),true,List.of(new RoleNavigationCatalog.Requirement(2,42,false)));var negative=new RoleNavigationCatalog.Node(base.key(),null,base.title(),base.kind(),base.path(),base.actionKey(),true,List.of(new RoleNavigationCatalog.Requirement(2,42,true)));assertNotEquals(new RoleNavigationCatalog(List.of(positive)).revision(),new RoleNavigationCatalog(List.of(negative)).revision());assertEquals(catalog().revision(),new RoleNavigationCatalog(List.of(n("UI_ACTION:2","MENU:2"),n("MENU:2","MENU:1"),n("MENU:1",null))).revision());}
    @Test void rejectsDisabledSelectionAndOverlappingDelta(){var disabled=new RoleNavigationCatalog.Node("MENU:1",null,"x","MENU","/","",false,List.of());assertThrows(IllegalArgumentException.class,()->new RoleNavigationCatalog(List.of(disabled)).validateSelection(Set.of("MENU:1")));assertThrows(IllegalArgumentException.class,()->catalog().applyDelta(Set.of(),Set.of("MENU:1"),Set.of("MENU:1")));}

    @Test void businessRelationClassificationInvalidatesOldCatalogDrafts() {
        var requirements=List.of(new RoleNavigationCatalog.Requirement(0,11,false),new RoleNavigationCatalog.Requirement(0,12,false));
        var own=new RoleNavigationCatalog.Node("MENU:1",null,"编辑","MENU","/items","",true,requirements,false,"","same",List.of(11L,12L),List.of());
        var independent=new RoleNavigationCatalog.Node("MENU:1",null,"编辑","MENU","/items","",true,requirements,false,"","same",List.of(11L),List.of(12L));
        assertNotEquals(new RoleNavigationCatalog(List.of(own)).revision(),new RoleNavigationCatalog(List.of(independent)).revision());
        assertEquals(requirements,independent.requirements());
    }

    @Test void describingAWorkloadDoesNotChangeGrantRequirementsSelectionOrRevision() {
        var dependencies=List.of(new WorkloadDependency("order.commit","order-worker","订单处理服务",WorkloadPhase.SUBMIT));
        var base=new RoleNavigationCatalog.Node("MENU:1",null,"提交","MENU","/order","",true,List.of(new RoleNavigationCatalog.Requirement(0,7,false)));
        var documented=new RoleNavigationCatalog.Node(base.key(),base.parentKey(),base.title(),base.kind(),base.path(),base.actionKey(),base.enabled(),base.requirements(),
            base.accountBaseline(),base.businessIssue(),base.dependencyRevision(),base.ownPermissionIds(),base.independentPermissionIds(),dependencies);
        var original=new RoleNavigationCatalog(List.of(base));
        var updated=new RoleNavigationCatalog(List.of(documented));
        assertEquals(original.revision(),updated.revision());
        assertEquals(base.requirements(),documented.requirements());
        assertEquals(original.applyDelta(Set.of(),Set.of(base.key()),Set.of()),updated.applyDelta(Set.of(),Set.of(base.key()),Set.of()));
        assertThrows(UnsupportedOperationException.class,()->documented.workloadDependencies().clear());
    }

    @Test void nestedTabsRequireTheCompleteSamePageParentChain() {
        var page = n("MENU:2", null);
        var tab = new RoleNavigationCatalog.Node("UI_ACTION:10", "MENU:2", "Modeling", "TAB", "/page", "modeling", true, List.of());
        var child = new RoleNavigationCatalog.Node("UI_ACTION:11", "UI_ACTION:10", "Drafts", "TAB", "/page", "drafts", true, List.of());
        var tree = new RoleNavigationCatalog(List.of(page, tab, child));
        assertDoesNotThrow(() -> tree.validateSelection(Set.of("MENU:2", "UI_ACTION:10", "UI_ACTION:11")));
        assertThrows(IllegalArgumentException.class, () -> tree.validateSelection(Set.of("MENU:2", "UI_ACTION:11")));
        assertEquals(Set.of("MENU:2", "UI_ACTION:10"), tree.applyDelta(Set.of("MENU:2"), Set.of("UI_ACTION:10"), Set.of()));
        var wrongPage = new RoleNavigationCatalog.Node("UI_ACTION:11", "UI_ACTION:10", "Drafts", "TAB", "/other", "drafts", true, List.of());
        assertThrows(IllegalArgumentException.class, () -> new RoleNavigationCatalog(List.of(page, tab, wrongPage)));
        var directory = new RoleNavigationCatalog.Node("MENU:2", null, "Directory", "DIRECTORY", "/page", "", true, List.of());
        assertThrows(IllegalArgumentException.class, () -> new RoleNavigationCatalog(List.of(directory, tab)));
    }

    @Test void tabsCarryButtonsButQueryButtonsCannotCarryChildren() {
        var tab = new RoleNavigationCatalog.Node("UI_ACTION:10","MENU:2","Platform users","TAB","/page","list",true,List.of());
        var query = n("UI_ACTION:11","UI_ACTION:10");
        var tree = new RoleNavigationCatalog(List.of(n("MENU:2",null),tab,query));
        assertThrows(IllegalArgumentException.class,()->tree.validateSelection(Set.of("MENU:2","UI_ACTION:11")));
        assertDoesNotThrow(()->tree.validateSelection(Set.of("MENU:2","UI_ACTION:10","UI_ACTION:11")));
        assertThrows(IllegalArgumentException.class,()->new RoleNavigationCatalog(List.of(n("MENU:2",null),tab,query,n("UI_ACTION:12","UI_ACTION:11"))));
    }
}
