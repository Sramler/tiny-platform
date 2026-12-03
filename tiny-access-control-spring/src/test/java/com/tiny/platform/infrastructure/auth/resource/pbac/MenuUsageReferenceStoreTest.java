package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuUsageReferences;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
class MenuUsageReferenceStoreTest {
    private static final MenuUsageReferences.Reference REFERENCE=new MenuUsageReferences.Reference(2,3,MenuUsageReferences.Usage.REFERENCE_PICKER);
    @BeforeEach void transaction(){TransactionSynchronizationManager.setActualTransactionActive(true);}
    @AfterEach void clear(){TransactionSynchronizationManager.clear();}
    @Test void sourceRevisionAndScopeAreRequiredBeforeTheReferenceSetIsRead(){
        var jdbc=new Database();var store=new MenuUsageReferenceStore(jdbc);
        jdbc.rows=List.of(Map.of("target_menu_id",2L,"api_endpoint_id",3L,"usage_kind","REFERENCE_PICKER"));
        var result=store.read(1,null);assertEquals("4",result.revision());assertEquals(List.of(REFERENCE),result.references());
        assertTrue(jdbc.queries.stream().allMatch(sql->sql.contains("tenant_id <=> ?")));
        jdbc.sourcePresent=false;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->store.read(1,null));
    }
    @Test void staleRevisionDoesNotDeleteAnyEdgesAndSuccessfulChangeDoesNotModifyOwnership(){
        var jdbc=new Database();var store=new MenuUsageReferenceStore(jdbc);var before=new MenuUsageReferenceStore.State("4",List.of());
        assertThrows(ResponseStatusException.class,()->store.change(1,null,7,new MenuUsageReferences.Change("3",List.of(REFERENCE)),before));
        assertTrue(jdbc.updates.isEmpty());
        store.change(1,null,7,new MenuUsageReferences.Change("4",List.of(REFERENCE)),before);
        assertEquals(3,jdbc.updates.size());assertTrue(jdbc.updates.getFirst().startsWith("UPDATE menu SET usage_reference_revision"));
        assertTrue(jdbc.updates.stream().noneMatch(sql->sql.contains("parent_id")||sql.contains("page_path")||sql.contains("role_permission")));
    }
    @Test void registeredProtocolMustMatchTheSelectedProviderAndApi(){
        var jdbc=new Database();var store=new MenuUsageReferenceStore(jdbc);
        assertThrows(IllegalArgumentException.class,()->store.validateEndpoints(null,"PLATFORM",List.of(REFERENCE)));
        jdbc.contractPresent=true;assertDoesNotThrow(()->store.validateEndpoints(null,"PLATFORM",List.of(REFERENCE)));
        String sql=jdbc.queries.getLast();assertTrue(sql.contains("provider.content_page_id IS NULL"));assertTrue(sql.contains("b.usage_contract"));assertTrue(sql.contains("provider.path=BINARY b.usage_target_path"));
        assertEquals(2L,jdbc.lastArguments[0]);assertEquals(3L,jdbc.lastArguments[1]);
    }
    @Test void sourceTargetAndApiReferencesBlockDeletionButDetachedObjectsPass(){
        var jdbc=new Database();var store=new MenuUsageReferenceStore(jdbc);
        jdbc.referenced=true;
        assertEquals(409,assertThrows(ResponseStatusException.class,()->store.requireMenuDetached(1)).getStatusCode().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->store.requireEndpointDetached(3)).getStatusCode().value());
        jdbc.referenced=false;assertDoesNotThrow(()->store.requireMenuDetached(1));assertDoesNotThrow(()->store.requireEndpointDetached(3));
    }
    @Test void duplicateOversizedOrUnknownUsageCommandsAreRejected(){
        assertThrows(IllegalArgumentException.class,()->new MenuUsageReferences.Change("1",List.of(REFERENCE,REFERENCE)));
        assertThrows(IllegalArgumentException.class,()->new MenuUsageReferences.Change("01",List.of()));
        assertThrows(IllegalArgumentException.class,()->new MenuUsageReferences.Reference(0,3,MenuUsageReferences.Usage.REFERENCE_PICKER));
        assertThrows(IllegalArgumentException.class,()->new MenuUsageReferences.Change("1",List.of()).unknown("grantPermission",true));
    }
    private static final class Database extends JdbcTemplate {
        boolean sourcePresent=true,contractPresent,referenced;
        List<Map<String,Object>> rows=List.of();List<String> updates=new ArrayList<>(),queries=new ArrayList<>();Object[] lastArguments;
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
            queries.add(sql);lastArguments=args;
            if(sql.startsWith("SELECT usage_reference_revision"))return sourcePresent?List.of(Map.of("usage_reference_revision",4)):List.of();
            if(sql.startsWith("SELECT target_menu_id"))return rows;
            if(sql.contains("JOIN api_resource_binding"))return contractPresent?List.of(Map.of("id",3L)):List.of();
            return referenced?List.of(Map.of("source_menu_id",1L,"api_endpoint_id",3L)):List.of();
        }
        @Override public int update(String sql,Object...args){updates.add(sql);return 1;}
    }
}
