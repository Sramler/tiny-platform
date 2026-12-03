package com.tiny.platform.infrastructure.workflow.pbac;

import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Actual consumers read the published head on every operation; no unversioned process cache. */
@Component
public final class WorkflowPublishedAssets implements com.tiny.platform.workflow.api.WorkflowPublicationRuntime {
    public static final Set<String> CONNECTORS=Set.of("platformTenantProvisioningConnector","platformTenantPlanChangeConnector",
        "platformTenantLifecycleConnector","platformPermissionPublishConnector","platformRoleBaselineConnector",
        "platformConnectorPublishConnector","platformTemplatePublishConnector","platformConfigChangeConnector");
    public static final String INPUT_LIMIT="workflow.business.maxSubmittedInputBytes";
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    public WorkflowPublishedAssets(DataSource source,ObjectMapper mapper){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;}
    public void assertConnectorEnabled(String connector) {
        if(!CONNECTORS.contains(connector))throw new AccessDeniedException("Registered native connector required");
        var payload=current("CONNECTOR",connector);
        if(payload!=null && !Boolean.TRUE.equals(payload.get("enabled")))throw new AccessDeniedException("Published connector configuration disables execution");
    }
    public int submittedInputLimit() {
        var payload=current("CONFIG",INPUT_LIMIT);if(payload==null)return 262144;
        Object value=payload.get("value");if(!(value instanceof Number n)||n.longValue()<1024||n.longValue()>262144||n.doubleValue()!=n.longValue())
            throw new AccessDeniedException("Invalid published workflow input limit");return n.intValue();
    }
    private Map<String,Object> current(String type,String key) {
        var rows=jdbc.queryForList("SELECT a.payload_json,a.scope_type,a.tenant_id,a.asset_type,a.asset_key,a.status FROM workflow_governance_asset_head h JOIN workflow_governance_asset a ON a.id=h.asset_id "
            +"WHERE BINARY h.asset_type=BINARY ? AND BINARY h.asset_key=BINARY ? FOR SHARE",type,key);
        if(rows.isEmpty())return null;
        if(rows.size()!=1||!"PLATFORM".equals(rows.getFirst().get("scope_type"))||rows.getFirst().get("tenant_id")!=null
            ||!type.equals(rows.getFirst().get("asset_type"))||!key.equals(rows.getFirst().get("asset_key"))||!"PUBLISHED".equals(rows.getFirst().get("status")))
            throw new AccessDeniedException("Invalid native published asset head");
        return mapper.readValue((String)rows.getFirst().get("payload_json"),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
    }
}
