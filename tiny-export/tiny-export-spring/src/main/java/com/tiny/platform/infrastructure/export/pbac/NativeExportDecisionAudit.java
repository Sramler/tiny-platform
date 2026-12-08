package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Current authorization decisions for native export/demo join their owning mutation transaction. */
@Component
public class NativeExportDecisionAudit implements Consumer<List<PbacExecutionService.AuditRecord>> {
    private static final int INSERT_BATCH_SIZE = NativeExportRowIterator.GENERATION_BATCH_ROWS;
    private static final String INSERT = """
        INSERT INTO authorization_audit_log
            (event_type,actor_user_id,tenant_id,scope_type,scope_id,module,resource_permission,event_detail,result,created_at)
        VALUES
        """;
    private static final String ROW = "('PBAC_DECISION',?,?,?,?,'native-export-demo',?,?,?,?)";

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public NativeExportDecisionAudit(DataSource source, ObjectMapper mapper) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void accept(List<PbacExecutionService.AuditRecord> records) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.hasResource(source)) {
            throw new IllegalStateException("Native decisions require the owning writable transaction");
        }
        if (records.isEmpty() || records.size() > 16_384) {
            throw new IllegalArgumentException("Bounded actual native decisions required");
        }

        for (int start = 0; start < records.size(); start += INSERT_BATCH_SIZE) {
            var batch = records.subList(start, Math.min(start + INSERT_BATCH_SIZE, records.size()));
            var parameters = new ArrayList<Object>(batch.size() * 8);
            for (var record : batch) {
                boolean platform = record.scope().kind() == PolicyModel.ScopeKind.PLATFORM;
                Long scopeId = platform ? null : Long.valueOf(record.scope().id());
                Long actorId = record.subjectId().matches("[1-9][0-9]*") ? Long.valueOf(record.subjectId()) : null;
                var actor = new SqlParameterValue(Types.BIGINT, actorId);
                var scope = new SqlParameterValue(Types.BIGINT, scopeId);
                Collections.addAll(parameters, actor, scope, platform ? "PLATFORM" : "TENANT", scope,
                        record.invocation().executionPoint(),
                        mapper.writeValueAsString(Map.of("subject", record.subjectId(),
                                "target", record.invocation().resourceId(),
                                "releaseEpoch", Long.toString(record.policyEpoch()))),
                        record.decision().outcome().name(), LocalDateTime.now());
            }
            int inserted = jdbc.update(INSERT + String.join(",", Collections.nCopies(batch.size(), ROW)),
                    parameters.toArray());
            if (inserted != batch.size()) {
                throw new IllegalStateException("Native decision audit insert count mismatch");
            }
        }
    }
}
