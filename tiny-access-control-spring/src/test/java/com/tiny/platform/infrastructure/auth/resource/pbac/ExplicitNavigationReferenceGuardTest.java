package com.tiny.platform.infrastructure.auth.resource.pbac;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ExplicitNavigationReferenceGuardTest {
    @Test void presentationOnlyChangesDoNotInvalidateRoleSelections(){var before=Map.<String,Object>of("parentId",1L,"type",1,"url","/page","component","Page","title","Old","sortOrder",1);var after=new HashMap<>(before);after.put("title","New");after.put("sortOrder",2);after.put("icon","user");assertFalse(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.MENU,before,after));after.put("parentId",2L);assertTrue(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.MENU,before,after));}
    @Test void typedCarrierUsesItsOwnDependencyFields(){var before=Map.<String,Object>of("parentMenuId","1","pagePath","/page","actionKey","view");var after=new HashMap<>(before);after.put("parentMenuId",1L);assertFalse(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,before,after));after.put("parentUiActionId",3L);assertTrue(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,before,after));}
    @Test void changingButtonToTabIsAProtectedTopologyMutation(){var before=Map.<String,Object>of("presentationKind","UI_ACTION");assertTrue(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,before,Map.of("presentationKind","TAB")));}
    @Test void requirementOrderAndBooleanRepresentationAreNotSemanticChanges(){var first=Map.<String,Object>of("permission_id",1L,"requirement_group",1,"negated",false);var second=Map.<String,Object>of("permission_id",2L,"requirement_group",2,"negated",true);assertFalse(ExplicitNavigationReferenceGuard.requirementsChanged(List.of(first,second),List.of(second,first)));assertFalse(ExplicitNavigationReferenceGuard.requirementsChanged(List.of(first),List.of(Map.of("permission_id",1L,"requirement_group",1,"negated",0))));assertTrue(ExplicitNavigationReferenceGuard.requirementsChanged(List.of(first),List.of(Map.of("permission_id",1L,"requirement_group",1,"negated",true))));}
    @Test void fixedPrerequisiteChangesAreProtectedEvenWhenPermissionAndGroupStayTheSame() {
        var before=Map.<String,Object>of("permission_id",7L,"requirement_group",1,"negated",false);
        var after=new HashMap<>(before);after.put("fixed_grant_condition","{\"kind\":\"constant\",\"value\":false}");
        assertTrue(ExplicitNavigationReferenceGuard.requirementsChanged(List.of(before),List.of(after)));
    }
}
