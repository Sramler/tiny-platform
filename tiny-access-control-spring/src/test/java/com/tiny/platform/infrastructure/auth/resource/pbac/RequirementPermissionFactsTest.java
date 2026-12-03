package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequirementPermissionFactsTest {
    private static final String SQL="SELECT permission_code,permission_name,enabled FROM permission WHERE id=? AND normalized_tenant_id=? FOR SHARE";
    private final Map<String,Object> entry=Map.of("permission_id",7L,"requirement_group",3,"negated",true);
    @Test void ownerLockedFactsAndLabelComeFromSameRead() {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(SQL,7L,11L)).thenReturn(List.of(Map.of("permission_code","test:read","permission_name","读取","enabled",1)));
        var resolved=RequirementPermissionFacts.resolve(jdbc,11L,Map.of("id","42"),entry,true,"test:read"::equals);
        assertEquals("42",resolved.facts().get("id"));assertEquals("REQUIREMENT",resolved.facts().get("projectionKind"));
        assertEquals(true,resolved.facts().get("negated"));assertEquals(3,resolved.facts().get("group"));
        assertEquals("读取",resolved.view(entry).permissionName());assertEquals("test:read",resolved.view(entry).permissionCode());
        verify(jdbc).queryForList(SQL,7L,11L);verifyNoMoreInteractions(jdbc);
    }
    @Test void disabledOrRetiredPermissionCanBeReadOrDetachedButCannotBeAttached() {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(SQL,7L,0L)).thenReturn(List.of(Map.of("permission_code","test:retired","permission_name","旧权限","enabled",false)));
        assertDoesNotThrow(()->RequirementPermissionFacts.resolve(jdbc,null,Map.of(),entry,false,a->false));
        assertThrows(AccessDeniedException.class,()->RequirementPermissionFacts.resolve(jdbc,null,Map.of(),entry,true,a->true));
        when(jdbc.queryForList(SQL,7L,0L)).thenReturn(List.of(Map.of("permission_code","test:retired","permission_name","旧权限","enabled",true)));
        assertThrows(AccessDeniedException.class,()->RequirementPermissionFacts.resolve(jdbc,null,Map.of(),entry,true,a->false));
    }
    @Test void rejectsFractionalAndOverflowBooleanFacts() {
        var jdbc=mock(JdbcTemplate.class);
        for(Object invalid:List.of(1.5, new java.math.BigInteger("18446744073709551617"), 2, "true")) {
            when(jdbc.queryForList(SQL,7L,0L)).thenReturn(List.of(Map.of("permission_code","test:read","permission_name","读取","enabled",invalid)));
            assertThrows(AccessDeniedException.class,()->RequirementPermissionFacts.resolve(jdbc,null,Map.of(),entry,false,a->true));
        }
    }
    @Test void missingOwnerPermissionFailsClosed() {
        var jdbc=mock(JdbcTemplate.class);when(jdbc.queryForList(SQL,7L,0L)).thenReturn(List.of());
        assertThrows(AccessDeniedException.class,()->RequirementPermissionFacts.resolve(jdbc,null,Map.of(),entry,false,a->true));
    }
}
