package com.tiny.platform.infrastructure.menu.pbac;

import java.util.*;
import java.lang.reflect.InvocationTargetException;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import org.springframework.security.access.AccessDeniedException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuScopeSelectionTest {
    @Test void uniquenessUsesScopeLevelAndDirectTemplateTargetIsStillDenied() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of());
        var service=mock(PbacMenuAdministration.class,CALLS_REAL_METHODS);
        var field=PbacMenuAdministration.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(service,jdbc);
        var context=new MenuTransaction.Context(1L,null,"carrier","update",null,null,null,null,null,null,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var definition=new MenuCommands.Definition("same","Same","/same","",false,0,"","",false,false,1,null,true);
        var unique=PbacMenuAdministration.class.getDeclaredMethod("unique",MenuTransaction.Context.class,Long.class,MenuCommands.Definition.class);unique.setAccessible(true);
        unique.invoke(service,context,null,definition);
        var args=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc,times(2)).queryForList(contains("AND resource_level=?"),args.capture());
        assertArrayEquals(new Object[]{null,"same","PLATFORM"},args.getAllValues().getFirst());
        assertArrayEquals(new Object[]{null,"/same","PLATFORM"},args.getAllValues().getLast());
        var facts=PbacMenuAdministration.class.getDeclaredMethod("facts",MenuTransaction.Context.class,Map.class);facts.setAccessible(true);
        var failure=assertThrows(InvocationTargetException.class,()->facts.invoke(null,context,Map.of("resource_level","TENANT","id",4530L)));
        assertInstanceOf(AccessDeniedException.class,failure.getCause());
    }

}
