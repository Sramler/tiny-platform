package com.tiny.platform.accesscontrol.domain.navigation;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
class NavigationRequirementGroupsTest {
    @Test void apiDependenciesAreConjoinedWithoutGrantingEveryAlternative() {
        var result=NavigationRequirementGroups.conjunction(List.of(
            List.of(new Requirement(0,1,false),new Requirement(1,2,false)),
            List.of(new Requirement(0,3,false),new Requirement(0,4,true)),
            List.of(new Requirement(0,3,false))));
        assertEquals(List.of(new Requirement(0,1,false),new Requirement(0,3,false),new Requirement(0,4,true),
            new Requirement(1,2,false),new Requirement(1,3,false),new Requirement(1,4,true)),result);
    }
    @Test void contradictoryAlternativesAreRemovedRatherThanFlattenedOrAllowed() {
        assertEquals(List.of(new Requirement(0,2,false),new Requirement(0,1,true)).stream().sorted(Comparator.comparingLong(Requirement::permissionId)).toList(),
            NavigationRequirementGroups.conjunction(List.of(List.of(new Requirement(0,1,false),new Requirement(1,2,false)),List.of(new Requirement(0,1,true)))));
        assertTrue(NavigationRequirementGroups.conjunction(List.of(List.of(new Requirement(0,1,false)),List.of(new Requirement(0,1,true)))).isEmpty());
    }
    @Test void selectedOperationAbsorbsOtherSharedApiAlternativesButKeepsFixedConditions() {
        var bounded=new Requirement(0,2,false,"scope-condition");
        assertEquals(List.of(bounded),NavigationRequirementGroups.conjunction(List.of(
            List.of(bounded),List.of(new Requirement(0,1,false),new Requirement(1,2,false),new Requirement(2,3,false)))));
        var alternatives=NavigationRequirementGroups.conjunction(List.of(List.of(
            new Requirement(0,2,false,"first-condition"),new Requirement(1,2,false,"second-condition"))));
        assertEquals(2,alternatives.size(),"Different fixed scopes are not interchangeable");
    }
    @Test void endpointMappingAndIssueParticipateInCatalogRevision() {
        var first=new RoleNavigationCatalog.Node("MENU:1",null,"Page","MENU","/page","",true,List.of(new Requirement(0,1,false)),false,"","endpoint-a");
        var second=new RoleNavigationCatalog.Node("MENU:1",null,"Page","MENU","/page","",true,first.requirements(),false,"","endpoint-b");
        assertNotEquals(new RoleNavigationCatalog(List.of(first)).revision(),new RoleNavigationCatalog(List.of(second)).revision());
    }
    @Test void explicitFixedConditionSurvivesDependencyIntersectionAndChangesCatalogRevision() {
        String fixed="{\"kind\":\"constant\",\"value\":false}";
        var expected=new Requirement(0,1,false,fixed);
        assertEquals(List.of(expected),NavigationRequirementGroups.conjunction(List.of(List.of(expected),List.of(new Requirement(0,1,false)))));
        assertTrue(NavigationRequirementGroups.conjunction(List.of(List.of(expected),List.of(new Requirement(0,1,false,"{\"kind\":\"constant\",\"value\":true}")))).isEmpty());
        var first=new RoleNavigationCatalog.Node("MENU:1",null,"页面","MENU","/page","",true,List.of(expected));
        var second=new RoleNavigationCatalog.Node("MENU:1",null,"页面","MENU","/page","",true,List.of(new Requirement(0,1,false)));
        assertNotEquals(new RoleNavigationCatalog(List.of(first)).revision(),new RoleNavigationCatalog(List.of(second)).revision());
    }
}
