package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class CarrierIdentifierConflictTest {
    private CarrierTransaction.Context context(CarrierKind kind,Long tenant){return new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,tenant,kind,false,"edit",null,null,null,null,null,null);}
    private static Map<String,Object> action(String name,String path,String key){return Map.of("name",name,"pagePath",path,"actionKey",key);}
    @Test void rejectsDuplicateNamesAndPageKeysEvenForDisabledRows(){
        var db=new Rows(Map.of("id",7L,"name","first","page_path","/page","action_key","create","enabled",false));
        assertConflict(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.UI_ACTION,null),null,action("first","/other","edit")),"资源标识");
        assertConflict(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.UI_ACTION,null),9L,action("second","/page","create")),"界面操作标识");
        assertDoesNotThrow(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.UI_ACTION,null),7L,action("first","/page","create")));
        assertDoesNotThrow(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.UI_ACTION,null),null,action("second","/other","create")));
    }
    @Test void apiParameterRenamingDoesNotBypassIdentityButDifferentMethodIsAllowed(){
        var db=new Rows(Map.of("id",7L,"name","api-one","uri","/items/{id}","method","GET"));
        assertConflict(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.API_ENDPOINT,3L),null,Map.of("name","api-two","uri","/items/{itemId}","method","GET")),"接口路径");
        assertDoesNotThrow(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.API_ENDPOINT,3L),null,Map.of("name","api-two","uri","/items/{id}","method","POST")));
        assertConflict(()->PbacCarrierAdministration.validateUnique(db,context(CarrierKind.API_ENDPOINT,3L),8L,Map.of("name","api-one","uri","/other","method","POST")),"资源标识");
    }
    private static void assertConflict(org.junit.jupiter.api.function.Executable action,String message){var e=assertThrows(ResponseStatusException.class,action);assertEquals(409,e.getStatusCode().value());assertTrue(e.getReason().contains(message));}
    private static class Rows extends JdbcTemplate {
        final Map<String,Object> row;Rows(Map<String,Object> row){this.row=row;}
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            assertTrue(sql.contains("FORCE INDEX (idx_"));assertTrue(sql.endsWith("FOR UPDATE"));
            boolean matches=sql.contains("name=?")?Objects.equals(row.get("name"),args[1]):sql.contains("page_path=?")?Objects.equals(row.get("page_path"),args[1])&&Objects.equals(row.get("action_key"),args[2]):Objects.equals(row.get("method"),args[1])&&row.get("uri").toString().replaceAll("\\{[^}]+}","{}").equals(args[2]);
            return matches?List.of(row):List.of();
        }
    }
}
