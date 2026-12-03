package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.dict.dto.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.data.domain.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Owns tenant authorization through commit; platform records are immutable tenant-side references. */
public final class PbacTenantDictionaryService {
    @FunctionalInterface public interface MutationAudit {void append(long tenant,String action,long epoch,Map<String,Object> before,Map<String,Object> after);}
    private final TenantDictionaryQueries queries;
    private final TenantDictionaryMutations mutations;
    public PbacTenantDictionaryService(DataSource source,DataSource projection,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> decisionAudit,MutationAudit mutationAudit) {
        var transaction=new TenantDictionaryTransaction(source,manager,releases,registry,clock,zone,recentAge,decisionAudit);queries=new TenantDictionaryQueries(source,projection,transaction,mapper);mutations=new TenantDictionaryMutations(source,transaction,mutationAudit::append);
    }
    public Page<DictTypeResponseDto> queryTypes(DictTypeQueryDto query,Pageable page){return queries.types(query,page);}
    public Optional<DictTypeResponseDto> findTypeById(long id){return queries.type(id,null);}
    public Optional<DictTypeResponseDto> findTypeByCode(String code){Objects.requireNonNull(code);return queries.type(null,code);}
    public List<DictTypeResponseDto> currentTypes(){return queries.currentTypes();}
    public long createType(TenantDictionaryCommands.Type command){return mutations.createType(command);}
    public void updateType(long id,TenantDictionaryCommands.Type command){mutations.updateType(id,command);}
    public void deleteType(long id){mutations.deleteTypes(List.of(id),false);}
    public void batchDeleteTypes(TenantDictionaryCommands.Batch command){mutations.deleteTypes(command.values(),true);}
    public Page<DictItemResponseDto> queryItems(DictItemQueryDto query,Pageable page){return queries.items(query,page);}
    public Optional<DictItemResponseDto> findItemById(long id){return queries.itemRows("detail",id,null,null,null).stream().findFirst();}
    public List<DictItemResponseDto> findItemsByType(long type){return queries.itemRows("type",null,type,null,null);}
    public List<DictItemResponseDto> findItemsByCode(String code){Objects.requireNonNull(code);return queries.itemRows("code",null,null,code,null);}
    public Map<String,String> getDictMap(String code){Objects.requireNonNull(code);var result=new LinkedHashMap<String,String>();for(var row:queries.itemRows("map",null,null,code,null))result.put(row.getValue(),row.getLabel());return Collections.unmodifiableMap(result);}
    public String getLabel(String code,String value){Objects.requireNonNull(code);Objects.requireNonNull(value);return queries.itemRows("label",null,null,code,value).stream().map(DictItemResponseDto::getLabel).findFirst().orElse(value);}
    public long createItem(TenantDictionaryCommands.Item command){return mutations.createItem(command);}
    public void updateItem(long id,TenantDictionaryCommands.Item command){mutations.updateItem(id,command);}
    public void deleteItem(long id){mutations.deleteItems(List.of(id),false);}
    public void batchDeleteItems(TenantDictionaryCommands.Batch command){mutations.deleteItems(command.values(),true);}
    public List<DictItemResponseDto> overlayCandidates(long type){return queries.itemRows("overlay-candidates",null,type,null,null);}
    public Optional<DictItemResponseDto> overlayDetail(long id){return queries.itemRows("overlay-detail",id,null,null,null).stream().findFirst();}
    public long createOverlay(TenantDictionaryCommands.OverlayCreate command){return mutations.createOverlay(command);}
    public void updateOverlay(long id,TenantDictionaryCommands.OverlayUpdate command){mutations.updateOverlay(id,command);}
    public void deleteOverlay(long id){mutations.deleteOverlay(id);}
}
