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

/** Final platform dictionary boundary; no caller-provided business callbacks or raw repositories. */
public final class PbacPlatformDictionaryService {
    @FunctionalInterface public interface MutationAudit {void append(String action,long epoch,Map<String,Object> before,Map<String,Object> after);}
    private final PlatformDictionaryQueries queries;
    private final PlatformDictionaryMutations mutations;
    private final PlatformDictionaryOverrides overrides;
    public PbacPlatformDictionaryService(DataSource source,DataSource projection,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> decisionAudit,MutationAudit mutationAudit) {
        var transaction=new PlatformDictionaryTransaction(source,manager,releases,registry,clock,zone,recentAge,decisionAudit);
        queries=new PlatformDictionaryQueries(source,projection,transaction,mapper);mutations=new PlatformDictionaryMutations(source,transaction,mutationAudit::append);overrides=new PlatformDictionaryOverrides(source,projection,transaction,mapper);
    }
    public Page<DictTypeResponseDto> queryTypes(DictTypeQueryDto query,Pageable page){return queries.types(query,page);}
    public Optional<DictTypeResponseDto> findTypeById(long id){return queries.type(id,null);}
    public Optional<DictTypeResponseDto> findTypeByCode(String code){Objects.requireNonNull(code);return queries.type(null,code);}
    public long createType(PlatformDictionaryCommands.Type command){return mutations.createType(command);}
    public void updateType(long id,PlatformDictionaryCommands.Type command){mutations.updateType(id,command);}
    public void deleteType(long id){mutations.deleteTypes(List.of(id),false);}
    public void batchDeleteTypes(PlatformDictionaryCommands.Batch command){mutations.deleteTypes(command.values(),true);}
    public Page<DictItemResponseDto> queryItems(DictItemQueryDto query,Pageable page){return queries.items(query,page);}
    public Optional<DictItemResponseDto> findItemById(long id){return queries.itemRows("detail",id,null,null,null).stream().findFirst();}
    public List<DictItemResponseDto> findItemsByType(long type){return queries.itemRows("type",null,type,null,null);}
    public List<DictItemResponseDto> findItemsByCode(String code){Objects.requireNonNull(code);return queries.itemRows("code",null,null,code,null);}
    public Map<String,String> getDictMap(String code){Objects.requireNonNull(code);var result=new LinkedHashMap<String,String>();for(var row:queries.itemRows("map",null,null,code,null))result.put(row.getValue(),row.getLabel());return Collections.unmodifiableMap(result);}
    public String getLabel(String code,String value){Objects.requireNonNull(code);Objects.requireNonNull(value);return queries.itemRows("label",null,null,code,value).stream().map(DictItemResponseDto::getLabel).findFirst().orElse(value);}
    public long createItem(PlatformDictionaryCommands.Item command){return mutations.createItem(command);}
    public void updateItem(long id,PlatformDictionaryCommands.Item command){mutations.updateItem(id,command);}
    public void deleteItem(long id){mutations.deleteItems(List.of(id),false);}
    public void batchDeleteItems(PlatformDictionaryCommands.Batch command){mutations.deleteItems(command.values(),true);}
    public List<PlatformDictOverrideSummaryDto> findTypeOverrideSummaries(long type){return overrides.summaries(type);}
    public List<PlatformDictOverrideDetailDto> findTypeOverrideDetails(long type,long tenant){return overrides.details(type,tenant);}
}
