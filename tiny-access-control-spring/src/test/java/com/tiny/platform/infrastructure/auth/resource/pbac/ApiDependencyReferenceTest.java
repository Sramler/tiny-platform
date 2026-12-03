package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ApiDependencyReferenceTest {
    @Test void eitherNamespaceBlocksRouteIdentityChangeAndDetachedEndpointPasses(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{
            var jdbc=new References();var store=new ApiDependencyStore(jdbc);
            for(String table:List.of("menu_api_dependency","ui_action_api_dependency")){
                jdbc.referenced=table;
                assertEquals(409,assertThrows(ResponseStatusException.class,()->store.requireEndpointDetached(7)).getStatusCode().value());
            }
            jdbc.referenced="";assertDoesNotThrow(()->store.requireEndpointDetached(7));
        }finally{TransactionSynchronizationManager.clear();}
    }
    @Test void normalSaveRetainsManagedGestureAndCannotLowerRequiredUsage() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var jdbc = org.mockito.Mockito.mock(JdbcTemplate.class);
            org.mockito.Mockito.when(jdbc.update(org.mockito.ArgumentMatchers.startsWith("UPDATE ui_action SET"),
                org.mockito.ArgumentMatchers.eq(true),org.mockito.ArgumentMatchers.eq(1L),org.mockito.ArgumentMatchers.isNull(),org.mockito.ArgumentMatchers.eq("4"))).thenReturn(1);
            var store=new ApiDependencyStore(jdbc);
            var before=new ApiDependencyStore.State("4",true,List.of(link(7),link(8)),List.of(8L));
            var drop=new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change("4",true,List.of(link(7)));
            assertEquals(409,assertThrows(ResponseStatusException.class,()->store.change(ApiDependencyStore.Owner.UI_ACTION,1,null,drop,before)).getStatusCode().value());
            org.mockito.Mockito.verifyNoInteractions(jdbc);
            var add=new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change("4",true,List.of(link(8),link(9)));
            assertThrows(IllegalArgumentException.class,()->add.unknown("dependencyUsage","OPTIONAL_GESTURE"));
            store.change(ApiDependencyStore.Owner.UI_ACTION,1,null,add,before);
            org.mockito.Mockito.verify(jdbc).update("DELETE FROM ui_action_api_dependency WHERE ui_action_id=? AND api_endpoint_id=?",1L,7L);
            org.mockito.Mockito.verify(jdbc).update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,?,?,?,?)",1L,9L,"EXECUTE","INDEPENDENT_ACTION","test:update",null);
            org.mockito.Mockito.verify(jdbc,org.mockito.Mockito.never()).update("DELETE FROM ui_action_api_dependency WHERE ui_action_id=? AND api_endpoint_id=?",1L,8L);
        } finally {TransactionSynchronizationManager.clear();}
    }
    private static com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Link link(long id) {
        return new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Link(id,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.EXECUTE,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.INDEPENDENT_ACTION,"test:update");
    }
    @Test void managedMetadataCannotBeChangedAndNewLegacyRowsAreRejectedBeforeWrites() {
        var before=new ApiDependencyStore.State("4",true,List.of(link(8)),List.of(8L));
        var changed=new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Link(8,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.VALIDATION,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.INDEPENDENT_ACTION,"test:update");
        assertThrows(ResponseStatusException.class,()->ApiDependencyStore.requirePreservedManagedLinks(
            new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change("4",true,List.of(changed)),before));
        var switchedPoint=new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Link(8,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.EXECUTE,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.INDEPENDENT_ACTION,"test:update","other.command");
        assertThrows(ResponseStatusException.class,()->ApiDependencyStore.requirePreservedManagedLinks(
            new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change("4",true,List.of(switchedPoint)),before));
        var legacy=new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Link(9,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.LEGACY,
            com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.INDEPENDENT_ACTION,null);
        assertThrows(IllegalArgumentException.class,()->ApiDependencyStore.requirePreservedManagedLinks(
            new com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change("4",true,List.of(link(8),legacy)),before));
    }
    private static class References extends JdbcTemplate {
        String referenced;
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args){return referenced!=null&&!referenced.isEmpty()&&sql.contains("FROM "+referenced+" ")?List.of(Map.of("api_endpoint_id",7)):List.of();}
    }
}
