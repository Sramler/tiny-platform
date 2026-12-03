package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

class NavigationRequirementRowsTest {
    private Map<String,Object> row(long carrier,long permission,int group,boolean negated) {
        var row=new HashMap<String,Object>();row.put("carrier",carrier);row.put("permission_id",permission);
        row.put("requirement_group",group);row.put("negated",negated);row.put("permission_code","action:"+permission);
        row.put("enabled",true);return row;
    }
    @Test void preservesGroupsAndNegationWithoutDecidingEmptySetSemantics() {
        var result=NavigationRequirementRows.parse(List.of(row(1,2,0,false),row(1,3,0,true),row(1,2,1,true)),null,"carrier","enabled",a->true);
        assertEquals(List.of(new NavigationRequirementRows.Requirement("action:2",0,false),
                new NavigationRequirementRows.Requirement("action:3",0,true),
                new NavigationRequirementRows.Requirement("action:2",1,true)),result.get(1L));
        assertTrue(NavigationRequirementRows.parse(List.of(),null,"carrier","enabled",a->true).isEmpty());
    }
    @Test void rejectsCrossOwnerDuplicateDisabledUnregisteredAndMalformedRows() {
        var drift=row(1,2,0,false);drift.put("tenant_id",9L);
        var disabled=row(1,2,0,false);disabled.put("enabled",false);
        var invalidBoolean=row(1,2,0,false);invalidBoolean.put("negated",2);
        var fractional=row(1,2,0,false);fractional.put("requirement_group",1.5);
        for(var invalid:List.of(drift,disabled,invalidBoolean,fractional,row(1,0,0,false),row(1,2,16,false)))
            assertThrows(AccessDeniedException.class,()->NavigationRequirementRows.parse(List.of(invalid),null,"carrier","enabled",a->true));
        assertThrows(AccessDeniedException.class,()->NavigationRequirementRows.parse(List.of(row(1,2,0,false),row(1,2,0,true)),null,"carrier","enabled",a->true));
        assertThrows(AccessDeniedException.class,()->NavigationRequirementRows.parse(List.of(row(1,2,0,false)),null,"carrier","enabled",a->false));
    }
    @Test void enforcesPerCarrierAndTotalBudgets() {
        var rows=new ArrayList<Map<String,Object>>();for(int i=1;i<=65;i++)rows.add(row(1,i,0,false));
        assertThrows(AccessDeniedException.class,()->NavigationRequirementRows.parse(rows,null,"carrier","enabled",a->true));
        assertThrows(AccessDeniedException.class,()->NavigationRequirementRows.parse(Collections.nCopies(64001,row(1,2,0,false)),null,"carrier","enabled",a->true));
    }
    @Test void pageAndButtonParentsUseTheSameGroupedAndNegatedRequirements() {
        var requirements=List.of(new NavigationRequirementRows.Requirement("read",0,false),new NavigationRequirementRows.Requirement("blocked",0,true));
        var present=com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.PRESENT;
        var absent=com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.NO_SOURCE;
        var denied=com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.POLICY_DENIED;
        assertTrue(NavigationRequirementRows.satisfied(requirements,Map.of("read",present,"blocked",absent)));
        assertFalse(NavigationRequirementRows.satisfied(requirements,Map.of("read",denied,"blocked",absent)));
        assertFalse(NavigationRequirementRows.satisfied(requirements,Map.of("read",present,"blocked",denied)));
        assertFalse(NavigationRequirementRows.satisfied(requirements,Map.of("read",present,"blocked",present)));
    }
}
