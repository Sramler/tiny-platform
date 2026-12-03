package com.tiny.platform.accesscontrol.domain.navigation;

import java.util.*;
import org.junit.jupiter.api.Test;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import static org.junit.jupiter.api.Assertions.*;

class ApiDependencyRulesTest {
    @Test void currentActionMustBePositiveInEveryAlternative() {
        assertEquals(Set.of(7L),ApiDependencyRules.mandatoryPositivePermissions(List.of(
            new Requirement(0,7,false),new Requirement(0,8,false),new Requirement(1,7,false),new Requirement(1,9,true))));
        assertTrue(ApiDependencyRules.mandatoryPositivePermissions(List.of(new Requirement(0,7,false),new Requirement(1,7,true))).isEmpty());
        assertTrue(ApiDependencyRules.mandatoryPositivePermissions(List.of()).isEmpty());
    }
    @Test void bothRelationsRequireExactActualActionAndNeverSkipAuthorization() {
        for(var relation:AuthorizationRelation.values()) {
            assertNotNull(ApiDependencyRules.issue(Purpose.EXECUTE,relation,"order:update","order:read",true));
            assertNotNull(ApiDependencyRules.issue(Purpose.EXECUTE,relation,"order:update",null,true));
            assertNull(ApiDependencyRules.issue(Purpose.EXECUTE,relation,"order:update","order:update",true));
        }
        assertNotNull(ApiDependencyRules.issue(Purpose.AUXILIARY_READ,AuthorizationRelation.CURRENT_ACTION,"order:update","order:update",false));
        assertNull(ApiDependencyRules.issue(Purpose.AUXILIARY_READ,AuthorizationRelation.INDEPENDENT_ACTION,"order:read","order:read",false));
    }
    @Test void readingPurposesRejectWritesButValidationMayUsePost() {
        for(var purpose:List.of(Purpose.AUXILIARY_READ,Purpose.REFERENCE_QUERY,Purpose.REFRESH)) {
            assertTrue(ApiDependencyRules.permitsMethod(purpose,"GET"));assertTrue(ApiDependencyRules.permitsMethod(purpose,"HEAD"));
            assertFalse(ApiDependencyRules.permitsMethod(purpose,"POST"));assertFalse(ApiDependencyRules.permitsMethod(purpose,"DELETE"));
        }
        assertTrue(ApiDependencyRules.permitsMethod(Purpose.VALIDATION,"POST"));
    }
}
