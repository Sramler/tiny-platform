package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Used inside the menu owner transaction, with explicit menu/API object decisions by the caller. */
public final class MenuUsageReferenceStore {
    public record State(String revision,List<MenuUsageReferences.Reference> references) {public State{references=List.copyOf(references);}}
    private final JdbcTemplate jdbc;
    public MenuUsageReferenceStore(JdbcTemplate jdbc){this.jdbc=Objects.requireNonNull(jdbc);}
    private static void held(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Owned usage reference transaction required");}
    public State read(long source,Long tenant){
        held();
        var revisions=jdbc.queryForList("SELECT usage_reference_revision FROM menu WHERE id=? AND tenant_id <=> ? FOR UPDATE",source,tenant);
        if(revisions.size()!=1)throw new AccessDeniedException("Current usage source page required");
        var rows=jdbc.queryForList("SELECT target_menu_id,api_endpoint_id,usage_kind FROM menu_usage_reference WHERE source_menu_id=? AND tenant_id <=> ? ORDER BY target_menu_id,api_endpoint_id,usage_kind LIMIT 101 FOR UPDATE",source,tenant);
        if(rows.size()>100)throw new AccessDeniedException("Usage reference budget exceeded");
        return new State(revisions.getFirst().get("usage_reference_revision").toString(),rows.stream().map(row->new MenuUsageReferences.Reference(number(row,"target_menu_id"),number(row,"api_endpoint_id"),MenuUsageReferences.Usage.valueOf(row.get("usage_kind").toString()))).toList());
    }
    public List<MenuUsageReferences.Incoming> incoming(long target,Long tenant){
        held();
        var rows=jdbc.queryForList("SELECT source_menu_id,target_menu_id,api_endpoint_id,usage_kind FROM menu_usage_reference WHERE target_menu_id=? AND tenant_id <=> ? ORDER BY source_menu_id,api_endpoint_id,usage_kind LIMIT 101 FOR SHARE",target,tenant);
        if(rows.size()>100)throw new AccessDeniedException("Incoming usage reference budget exceeded");
        return rows.stream().map(row->new MenuUsageReferences.Incoming(number(row,"source_menu_id"),number(row,"target_menu_id"),number(row,"api_endpoint_id"),MenuUsageReferences.Usage.valueOf(row.get("usage_kind").toString()))).toList();
    }
    public List<MenuUsageReferences.Reference> availableContracts(Long tenant,String level){
        held();
        var rows=jdbc.queryForList("SELECT provider.id target_menu_id,a.id api_endpoint_id,b.usage_contract usage_kind FROM api_endpoint a JOIN api_resource_binding b ON BINARY b.http_method=BINARY a.method AND BINARY b.route_template=BINARY a.uri JOIN menu provider ON BINARY provider.path=BINARY b.usage_target_path AND provider.tenant_id <=> a.tenant_id AND BINARY provider.resource_level=BINARY a.resource_level AND provider.type=1 AND provider.enabled=TRUE AND provider.content_page_id IS NULL WHERE a.tenant_id <=> ? AND BINARY a.resource_level=BINARY ? AND a.enabled=TRUE AND (b.scope='PLATFORM_OR_TENANT' OR b.scope=a.resource_level) AND BINARY b.usage_contract=BINARY 'REFERENCE_PICKER' ORDER BY provider.id,a.id LIMIT 101",tenant,level);
        if(rows.size()>100)throw new AccessDeniedException("Reference contract candidate budget exceeded");
        return rows.stream().map(row->new MenuUsageReferences.Reference(number(row,"target_menu_id"),number(row,"api_endpoint_id"),MenuUsageReferences.Usage.valueOf(row.get("usage_kind").toString()))).toList();
    }
    public void validateEndpoints(Long tenant,String level,List<MenuUsageReferences.Reference> references){
        held();
        for(var reference:references){
            var registered=jdbc.queryForList("SELECT a.id FROM api_endpoint a JOIN api_resource_binding b ON BINARY b.http_method=BINARY a.method AND BINARY b.route_template=BINARY a.uri JOIN menu provider ON provider.id=? AND BINARY provider.path=BINARY b.usage_target_path AND provider.tenant_id <=> a.tenant_id AND BINARY provider.resource_level=BINARY a.resource_level AND provider.type=1 AND provider.enabled=TRUE AND provider.content_page_id IS NULL WHERE a.id=? AND a.tenant_id <=> ? AND BINARY a.resource_level=BINARY ? AND a.enabled=TRUE AND (b.scope='PLATFORM_OR_TENANT' OR b.scope=a.resource_level) AND BINARY b.usage_contract=BINARY ? LIMIT 2 FOR SHARE",reference.targetMenuId(),reference.apiEndpointId(),tenant,level,reference.usage().name());
            if(registered.size()!=1)throw new IllegalArgumentException("Selected API does not provide the registered reference usage contract");
        }
    }
    public void change(long source,Long tenant,long actor,MenuUsageReferences.Change command,State before){
        held();
        if(!before.revision().equals(command.expectedRevision()))throw new ResponseStatusException(HttpStatus.CONFLICT,"跨模块使用登记已变更，请重新读取");
        if(jdbc.update("UPDATE menu SET usage_reference_revision=usage_reference_revision+1 WHERE id=? AND tenant_id <=> ? AND usage_reference_revision=?",source,tenant,command.expectedRevision())!=1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"跨模块使用登记已变更，请重新读取");
        jdbc.update("DELETE FROM menu_usage_reference WHERE source_menu_id=? AND tenant_id <=> ?",source,tenant);
        for(var reference:command.references())
            jdbc.update("INSERT INTO menu_usage_reference(source_menu_id,target_menu_id,api_endpoint_id,usage_kind,tenant_id,created_by,created_at) VALUES(?,?,?,?,?,?,NOW(6))",source,reference.targetMenuId(),reference.apiEndpointId(),reference.usage().name(),tenant,actor);
    }
    public void requireMenuDetached(long id){
        held();
        if(!jdbc.queryForList("SELECT source_menu_id FROM menu_usage_reference WHERE source_menu_id=? LIMIT 1 FOR SHARE",id).isEmpty()
                || !jdbc.queryForList("SELECT source_menu_id FROM menu_usage_reference WHERE target_menu_id=? LIMIT 1 FOR SHARE",id).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"页面仍有跨模块使用登记，请先解除登记");
    }
    public void requireEndpointDetached(long id){
        held();
        if(!jdbc.queryForList("SELECT api_endpoint_id FROM menu_usage_reference WHERE api_endpoint_id=? LIMIT 1 FOR SHARE",id).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"接口仍被跨模块使用，请先解除登记");
    }
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
}
