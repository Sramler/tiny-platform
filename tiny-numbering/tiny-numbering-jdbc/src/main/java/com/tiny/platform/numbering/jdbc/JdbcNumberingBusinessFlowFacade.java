package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import com.tiny.platform.numbering.core.DocumentNumberTransactionExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class JdbcNumberingBusinessFlowFacade implements NumberingBusinessFlowFacade {
    private final JdbcClient jdbc;
    private final CurrentTenantProvider tenants;
    private final DocumentNumberTransactionExecutor transactions;
    private final Clock clock;

    public JdbcNumberingBusinessFlowFacade(JdbcClient jdbc, CurrentTenantProvider tenants,
            DocumentNumberTransactionExecutor transactions, Clock clock) {
        this.jdbc = jdbc; this.tenants = tenants; this.transactions = transactions; this.clock = clock;
    }

    @Override
    public ExternalNumberMapping registerExternalNumber(RegisterExternalNumberCommand command) {
        require(command.aggregateType(), "aggregateType"); require(command.aggregateId(), "aggregateId");
        require(command.externalSystem(), "externalSystem"); require(command.externalType(), "externalType");
        require(command.externalNumber(), "externalNumber"); require(command.requestId(), "requestId");
        String tenantId = tenants.requiredTenantId();
        return transactions.required(() -> {
            var replay = findExternalByRequest(tenantId, command.requestId());
            if (replay != null) return replay;
            String id = UUID.randomUUID().toString(); Instant now = clock.instant();
            String metadata = json(command.metadata());
            jdbc.sql("""
                    INSERT INTO numbering_external_identifier
                      (id, tenant_id, aggregate_type, aggregate_id, external_system,
                       external_type, external_number, metadata_json, request_id, created_at)
                    VALUES (:id,:tenantId,:aggregateType,:aggregateId,:system,:externalType,
                            :externalNumber,:metadata,:requestId,:now)
                    """).params(Map.of("id", id, "tenantId", tenantId,
                    "aggregateType", command.aggregateType(), "aggregateId", command.aggregateId(),
                    "system", command.externalSystem(), "externalType", command.externalType(),
                    "externalNumber", command.externalNumber(), "metadata", metadata,
                    "requestId", command.requestId(), "now", now)).update();
            appendOutbox(tenantId, "EXTERNAL_NUMBER_REGISTERED", command.aggregateType(),
                    command.aggregateId(), id, command.requestId(), now);
            return new ExternalNumberMapping(id, command.aggregateType(), command.aggregateId(),
                    command.externalSystem(), command.externalType(), command.externalNumber(),
                    metadata, command.requestId(), now);
        });
    }

    @Override
    public BusinessNumberRelation link(LinkBusinessNumberCommand command) {
        if (command.relationType() == null) throw new IllegalArgumentException("relationType is required");
        require(command.sourceType(), "sourceType"); require(command.sourceId(), "sourceId");
        require(command.targetType(), "targetType"); require(command.targetId(), "targetId");
        require(command.requestId(), "requestId");
        if (command.sourceType().equals(command.targetType()) && command.sourceId().equals(command.targetId()))
            throw new IllegalArgumentException("self relation is not allowed");
        String tenantId = tenants.requiredTenantId();
        return transactions.required(() -> {
            var replay = findRelationByRequest(tenantId, command.requestId());
            if (replay != null) return replay;
            String id = UUID.randomUUID().toString(); Instant now = clock.instant();
            String metadata = json(command.metadata());
            jdbc.sql("""
                    INSERT INTO numbering_business_relation
                      (id, tenant_id, relation_type, source_type, source_id, target_type,
                       target_id, metadata_json, request_id, created_at)
                    VALUES (:id,:tenantId,:relationType,:sourceType,:sourceId,:targetType,
                            :targetId,:metadata,:requestId,:now)
                    """).params(Map.of("id", id, "tenantId", tenantId,
                    "relationType", command.relationType().name(), "sourceType", command.sourceType(),
                    "sourceId", command.sourceId(), "targetType", command.targetType(),
                    "targetId", command.targetId(), "metadata", metadata,
                    "requestId", command.requestId(), "now", now)).update();
            appendOutbox(tenantId, "BUSINESS_NUMBER_LINKED", command.sourceType(),
                    command.sourceId(), id, command.requestId(), now);
            return new BusinessNumberRelation(id, command.relationType(), command.sourceType(),
                    command.sourceId(), command.targetType(), command.targetId(), metadata,
                    command.requestId(), now);
        });
    }

    @Override
    public List<ExternalNumberMapping> externalNumbers(String type, String id) {
        return jdbc.sql("""
                SELECT * FROM numbering_external_identifier WHERE tenant_id=:tenantId
                  AND aggregate_type=:type AND aggregate_id=:id ORDER BY created_at,id
                """).param("tenantId", tenants.requiredTenantId()).param("type", type).param("id", id)
                .query((rs, row) -> external(rs)).list();
    }

    @Override
    public List<BusinessNumberRelation> relations(String type, String id) {
        return jdbc.sql("""
                SELECT * FROM numbering_business_relation WHERE tenant_id=:tenantId AND
                  ((source_type=:type AND source_id=:id) OR (target_type=:type AND target_id=:id))
                ORDER BY created_at,id
                """).param("tenantId", tenants.requiredTenantId()).param("type", type).param("id", id)
                .query((rs, row) -> relation(rs)).list();
    }

    private ExternalNumberMapping findExternalByRequest(String tenantId, String requestId) {
        return jdbc.sql("SELECT * FROM numbering_external_identifier WHERE tenant_id=:tenantId AND request_id=:requestId")
                .param("tenantId", tenantId).param("requestId", requestId).query((rs, row) -> external(rs)).optional().orElse(null);
    }
    private BusinessNumberRelation findRelationByRequest(String tenantId, String requestId) {
        return jdbc.sql("SELECT * FROM numbering_business_relation WHERE tenant_id=:tenantId AND request_id=:requestId")
                .param("tenantId", tenantId).param("requestId", requestId).query((rs, row) -> relation(rs)).optional().orElse(null);
    }
    private ExternalNumberMapping external(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ExternalNumberMapping(rs.getString("id"), rs.getString("aggregate_type"), rs.getString("aggregate_id"),
                rs.getString("external_system"), rs.getString("external_type"), rs.getString("external_number"),
                rs.getString("metadata_json"), rs.getString("request_id"), rs.getTimestamp("created_at").toInstant());
    }
    private BusinessNumberRelation relation(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new BusinessNumberRelation(rs.getString("id"), BusinessNumberRelationType.valueOf(rs.getString("relation_type")),
                rs.getString("source_type"), rs.getString("source_id"), rs.getString("target_type"), rs.getString("target_id"),
                rs.getString("metadata_json"), rs.getString("request_id"), rs.getTimestamp("created_at").toInstant());
    }
    private void appendOutbox(String tenantId, String eventType, String type, String aggregateId,
            String payloadId, String requestId, Instant now) {
        jdbc.sql("""
                INSERT INTO numbering_outbox_event
                  (id, tenant_id, event_type, aggregate_type, aggregate_id, payload_json,
                   request_id, status, attempts, occurred_at, available_at, created_at)
                VALUES (:id,:tenantId,:eventType,:type,:aggregateId,:payload,:requestId,
                        'PENDING',0,:now,:now,:now)
                """).params(Map.of("id", UUID.randomUUID().toString(), "tenantId", tenantId,
                "eventType", eventType, "type", type, "aggregateId", aggregateId,
                "payload", "{\"id\":\"" + escape(payloadId) + "\"}",
                "requestId", requestId, "now", now)).update();
    }
    private static String json(Map<String, String> values) {
        if (values == null || values.isEmpty()) return "{}";
        return values.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> "\"" + escape(e.getKey()) + "\":\"" + escape(e.getValue()) + "\"")
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }
    private static String escape(String value) {
        if(value==null)throw new IllegalArgumentException("Null metadata is not supported");
        var out=new StringBuilder();
        for(int index=0;index<value.length();index++) {
            char ch=value.charAt(index);
            if(ch=='\\'||ch=='"')out.append('\\').append(ch);
            else if(ch<0x20||Character.isSurrogate(ch))out.append(String.format(java.util.Locale.ROOT,"\\u%04x",(int)ch));
            else out.append(ch);
        }
        return out.toString();
    }
    private static void require(String value, String name) { if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required"); }
}
