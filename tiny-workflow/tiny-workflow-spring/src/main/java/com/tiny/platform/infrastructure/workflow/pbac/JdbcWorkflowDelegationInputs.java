package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.workflow.api.WorkflowDelegationInputs;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

public final class JdbcWorkflowDelegationInputs implements WorkflowDelegationInputs {
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    public JdbcWorkflowDelegationInputs(DataSource source,ObjectMapper mapper){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;}
    @Override public Input read(DelegationAuthority.Binding binding){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Workflow input read requires fenced business transaction");
        var rows=jdbc.queryForList("SELECT id,submitted_subject_id,scope_type,tenant_id,process_key,process_definition_id,process_instance_id,payload_json,submitted_input_keys,status FROM workflow_business_request WHERE submitted_input_hash=? AND BINARY scope_type=BINARY ? AND tenant_id <=> ? ORDER BY id LIMIT 2 FOR UPDATE",binding.inputHash(),binding.scopeType(),binding.scopeId());
        if(rows.size()!=1 || Set.of("REJECTED","START_FAILED","FAILED","COMPLETED","CANCELLED").contains(rows.getFirst().get("status")))throw new AccessDeniedException("Unique live immutable workflow input required");var row=rows.getFirst();
        var definitions=jdbc.queryForList("SELECT KEY_,TENANT_ID_,SUSPENSION_STATE_ FROM ACT_RE_PROCDEF WHERE ID_=? FOR SHARE",row.get("process_definition_id"));
        if(definitions.size()!=1 || !Objects.equals(row.get("process_key"),definitions.getFirst().get("KEY_"))
                || !Objects.equals(binding.scopeId()==null?null:binding.scopeId().toString(),definitions.getFirst().get("TENANT_ID_"))
                || ((Number)definitions.getFirst().get("SUSPENSION_STATE_")).intValue()!=1)throw new AccessDeniedException("Exact current workflow definition required");
        Object submitted=row.get("submitted_subject_id");
        if(!(submitted instanceof Number subject)||subject.longValue()<=0||row.get("process_instance_id")==null)
            throw new AccessDeniedException("Persisted submitting subject and native instance required");
        var instances=jdbc.queryForList("SELECT PROC_DEF_ID_,TENANT_ID_,BUSINESS_KEY_ FROM ACT_RU_EXECUTION WHERE ID_=? AND PROC_INST_ID_=ID_ FOR SHARE",row.get("process_instance_id"));
        if(instances.size()!=1||!Objects.equals(instances.getFirst().get("PROC_DEF_ID_"),row.get("process_definition_id"))
            ||!Objects.equals(instances.getFirst().get("TENANT_ID_"),binding.scopeId()==null?null:binding.scopeId().toString())
            ||!Objects.equals(instances.getFirst().get("BUSINESS_KEY_"),"pbac-request:"+row.get("id")))
            throw new AccessDeniedException("Exact persisted native instance/definition/business key required");
        var payload=mapper.readValue(String.valueOf(row.get("payload_json")),LinkedHashMap.class);
        var rawKeys=mapper.readValue(String.valueOf(row.get("submitted_input_keys")),java.util.List.class);
        if(rawKeys==null || rawKeys.isEmpty() || rawKeys.size()>256 || rawKeys.stream().anyMatch(key->!(key instanceof String)))
            throw new AccessDeniedException("Canonical immutable workflow input keys required");
        @SuppressWarnings("unchecked") var original=com.tiny.platform.workflow.api.WorkflowBusinessInput.original(payload,(java.util.List<String>)rawKeys);
        try {
            String actual=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(original)));
            if(!binding.inputHash().equals(actual))throw new AccessDeniedException("Persisted immutable workflow input changed");
        } catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        return new Input(((Number)row.get("id")).longValue(),subject.longValue(),String.valueOf(row.get("process_key")),String.valueOf(row.get("process_definition_id")),
            row.get("process_instance_id")==null?null:String.valueOf(row.get("process_instance_id")),binding.inputHash(),original);
    }
}
