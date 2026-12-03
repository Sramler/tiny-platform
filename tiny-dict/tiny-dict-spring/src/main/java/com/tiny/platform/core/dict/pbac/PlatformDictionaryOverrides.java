package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.dict.dto.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

/** Explicit platform governance projections retain tenant ownership as a policy fact. */
final class PlatformDictionaryOverrides {
    private final JdbcTemplate jdbc;
    private final DictionaryCurrentProjection current;
    private final PlatformDictionaryTransaction authorization;
    private final ObjectMapper mapper;
    PlatformDictionaryOverrides(DataSource source,DataSource projection,PlatformDictionaryTransaction authorization,ObjectMapper mapper){current=new DictionaryCurrentProjection(source,projection);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authorization=authorization;this.mapper=mapper;}
    List<PlatformDictOverrideSummaryDto> summaries(long type) {
        positive(type);
        return authorization.execute("override","summary",context->{lock(type,null);var plan=authorization.plan(context,bindings(false));var args=new HashMap<String,Object>(plan.parameters());args.put("type",type);
            String relation="(SELECT NULL tenant_id,1 row_exists,CONCAT(t.id,':',n.id) resource_id,CAST(t.id AS CHAR) type_key,t.dict_code,CAST(n.id AS CHAR) owner_key,n.lifecycle_status,n.id owner_id,n.code tenant_code,n.name tenant_name "
                +"FROM dict_type t CROSS JOIN tenant n WHERE t.id=:type AND t.tenant_id IS NULL AND n.deleted_at IS NULL) r";
            String baseline="(SELECT COUNT(*) FROM dict_item b WHERE b.dict_type_id=:type AND b.tenant_id IS NULL)";
            String overridden="(SELECT COUNT(*) FROM dict_item b WHERE b.dict_type_id=:type AND b.tenant_id IS NULL AND EXISTS(SELECT 1 FROM dict_item o WHERE o.dict_type_id=b.dict_type_id AND o.tenant_id=r.owner_id AND o.baseline_item_id=b.id))";
            String orphan="(SELECT COUNT(*) FROM dict_item o WHERE o.dict_type_id=:type AND o.tenant_id=r.owner_id AND NOT EXISTS(SELECT 1 FROM dict_item b WHERE b.id=o.baseline_item_id AND b.dict_type_id=o.dict_type_id AND b.tenant_id IS NULL))";
            var rows=current.read("SELECT r.*,"+baseline+" baseline_count,"+overridden+" overridden_count,"+orphan+" orphan_count FROM "+relation+" WHERE "+plan.predicate()+" ORDER BY r.owner_id LIMIT 1001",args,candidates->lockOwners(candidates),(rs,index)->{
                authorization.authorizeRead(context,"summary",rs.getString("resource_id"),DictionaryReadFacts.read(rs,bindings(false)));var dto=new PlatformDictOverrideSummaryDto();dto.setTenantId(rs.getLong("owner_id"));dto.setTenantCode(rs.getString("tenant_code"));dto.setTenantName(rs.getString("tenant_name"));dto.setBaselineCount(rs.getInt("baseline_count"));dto.setOverriddenCount(rs.getInt("overridden_count"));dto.setInheritedCount(dto.getBaselineCount()-dto.getOverriddenCount());dto.setOrphanOverlayCount(rs.getInt("orphan_count"));return dto;});
            bounded(rows);authorization.fresh(context);return List.copyOf(rows);});
    }
    List<PlatformDictOverrideDetailDto> details(long type,long tenant) {
        positive(type);positive(tenant);
        return authorization.execute("override","read",context->{lock(type,tenant);var plan=authorization.plan(context,bindings(true));var args=new HashMap<String,Object>(plan.parameters());args.put("type",type);args.put("owner",tenant);
            String common="NULL tenant_id,1 row_exists,CAST(t.id AS CHAR) type_key,t.dict_code,CAST(n.id AS CHAR) owner_key,n.lifecycle_status,";
            String baseline="SELECT "+common+"CONCAT(t.id,':',n.id,':',b.value) resource_id,b.value,b.label baseline_label,o.label overlay_label,CASE WHEN o.id IS NULL THEN b.label ELSE o.label END label,CASE WHEN o.id IS NULL THEN 'INHERITED' ELSE 'OVERRIDDEN' END status,b.sort_order,b.id sort_id "
                +"FROM dict_type t JOIN tenant n ON n.id=:owner AND n.deleted_at IS NULL JOIN dict_item b ON b.dict_type_id=t.id AND b.tenant_id IS NULL LEFT JOIN dict_item o ON o.dict_type_id=t.id AND o.tenant_id=n.id AND o.baseline_item_id=b.id WHERE t.id=:type AND t.tenant_id IS NULL";
            String orphan="SELECT "+common+"CONCAT(t.id,':',n.id,':',o.value) resource_id,o.value,NULL baseline_label,o.label overlay_label,o.label label,'ORPHAN_OVERLAY' status,o.sort_order,o.id sort_id "
                +"FROM dict_type t JOIN tenant n ON n.id=:owner AND n.deleted_at IS NULL JOIN dict_item o ON o.dict_type_id=t.id AND o.tenant_id=n.id WHERE t.id=:type AND t.tenant_id IS NULL AND NOT EXISTS(SELECT 1 FROM dict_item b WHERE b.id=o.baseline_item_id AND b.dict_type_id=t.id AND b.tenant_id IS NULL)";
            var rows=current.read("SELECT r.* FROM ("+baseline+" UNION ALL "+orphan+") r WHERE "+plan.predicate()+" ORDER BY r.sort_order,r.sort_id LIMIT 1001",args,candidates->{},(rs,index)->{
                authorization.authorizeRead(context,"read",rs.getString("resource_id"),DictionaryReadFacts.read(rs,bindings(true)));var dto=new PlatformDictOverrideDetailDto();dto.setValue(rs.getString("value"));dto.setStatus(rs.getString("status"));dto.setBaselineLabel(rs.getString("baseline_label"));dto.setOverlayLabel(rs.getString("overlay_label"));dto.setEffectiveLabel(rs.getString("label"));dto.setLabelChanged(!Objects.equals(dto.getBaselineLabel(),dto.getEffectiveLabel()));return dto;});
            bounded(rows);authorization.fresh(context);return List.copyOf(rows);});
    }
    private void lockOwners(javax.sql.rowset.CachedRowSet rows){
        for(long owner:DictionaryCurrentProjection.ids(rows,"owner_id"))jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND deleted_at IS NULL FOR SHARE",owner);
    }
    private void lock(long type,Long tenant){
        if(jdbc.queryForList("SELECT id FROM dict_type WHERE id=? AND tenant_id IS NULL FOR SHARE",type).size()!=1)throw new AccessDeniedException("Platform dictionary type required");
        if(tenant!=null&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND deleted_at IS NULL FOR SHARE",tenant).size()!=1)throw new AccessDeniedException("Current tenant required");
        // All owned item/overlay commands acquire this exact type before mutating its members.
        // The retained parent lock stabilizes baseline/overlay relationships without locking every item.
    }
    private static SqlPolicyQueryCompiler.Bindings bindings(boolean detail){var columns=new HashMap<PolicyModel.Attribute,String>();
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),"r.resource_id");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"r.row_exists");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeId"))),"r.type_key");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),"r.dict_code");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerTenantId"))),"r.owner_key");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerLifecycle"))),"r.lifecycle_status");
        if(detail){columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("value"))),"r.value");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("label"))),"r.label");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("sortOrder"))),"r.sort_order");}
        return new SqlPolicyQueryCompiler.Bindings("r.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-dict.item.create").attributeSchema());}
    private void bounded(List<?> rows){if(rows.size()>1000||mapper.writeValueAsBytes(rows).length>1024*1024)throw new IllegalStateException("Dictionary overlay projection exceeds budget");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive identifier required");}
}
