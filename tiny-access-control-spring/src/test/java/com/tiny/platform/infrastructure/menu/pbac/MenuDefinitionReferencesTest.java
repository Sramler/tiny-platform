package com.tiny.platform.infrastructure.menu.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class MenuDefinitionReferencesTest {
    @Test void childrenProtectPathAndTypeWithoutNavigationGrants() {
        var jdbc=new References();jdbc.children=true;
        assertEquals(409,assertThrows(ResponseStatusException.class,()->PbacMenuAdministration.validateDefinitionReferences(jdbc,7,definition("/old",1),definition("/new",1))).getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->PbacMenuAdministration.validateDefinitionReferences(jdbc,7,definition("/old",1),definition("/old",0)));
        assertDoesNotThrow(()->PbacMenuAdministration.validateDefinitionReferences(jdbc,7,definition("/old",1),definition("/old",1)));
    }
    @Test void apiDependenciesProtectPageTypeAndDetachedPageCanChange() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var jdbc=new References();jdbc.dependencies=true;
            assertThrows(ResponseStatusException.class,()->PbacMenuAdministration.validateDefinitionReferences(jdbc,7,definition("/old",1),definition("/old",0)));
            jdbc.dependencies=false;
            assertDoesNotThrow(()->PbacMenuAdministration.validateDefinitionReferences(jdbc,7,definition("/old",1),definition("/new",0)));
        } finally {TransactionSynchronizationManager.clear();}
    }
    private Map<String,Object> definition(String path,int type){return Map.of("url",path,"type",type);}
    private static class References extends JdbcTemplate {
        boolean children,dependencies;
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            return (sql.contains("FROM ui_action")?children:dependencies)?List.of(Map.of("id",1)):List.of();
        }
    }
}
