package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class MenuIdentifierConflictTest {
    @Test void directoriesAndPagesShareIdentifierAndPathNamespaceAndEditExcludesSelf(){
        var context=new MenuTransaction.Context(1,null,"menu","update",null,null,null,null,null,null,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var db=new Rows();
        for(int type:List.of(0,1)){
            assertEquals(409,assertThrows(ResponseStatusException.class,()->PbacMenuAdministration.validateUnique(db,context,null,definition("existing","/other",type))).getStatusCode().value());
            assertThrows(ResponseStatusException.class,()->PbacMenuAdministration.validateUnique(db,context,8L,definition("other","/existing",type)));
            assertDoesNotThrow(()->PbacMenuAdministration.validateUnique(db,context,7L,definition("existing","/existing",type)));
            assertDoesNotThrow(()->PbacMenuAdministration.validateUnique(db,context,null,definition("new-resource","/other",type)));
        }
    }
    private MenuCommands.Definition definition(String name,String path,int type){return new MenuCommands.Definition(name,"名称",path,"",true,0,"","",false,false,type,null,true);}
    private static class Rows extends JdbcTemplate {
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            assertTrue(sql.contains("FORCE INDEX (idx_menu_owner_"));assertTrue(sql.endsWith("FOR UPDATE"));assertNull(args[0]);
            return (sql.contains("name=?")?"existing":"/existing").equals(args[1])?List.of(Map.of("id",7L)):List.of();
        }
    }
}
