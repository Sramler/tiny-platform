package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.core.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class JdbcDocumentNumberRuleAdministrationStore
        implements DocumentNumberRuleAdministrationStore {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcDocumentNumberRuleAdministrationStore(
            JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    public DocumentNumberRuleDraft saveDraft(
            String tenantId, DocumentNumberRule definition, Instant now) {
        return required(transactions.execute(status -> {
            ensureRule(tenantId, definition.ruleCode(), now);
            RuleRow rule = lockRule(tenantId, definition.ruleCode());
            int version = jdbc.sql("""
                            SELECT COALESCE(MAX(version_no), 0) + 1
                            FROM document_number_rule_version
                            WHERE tenant_id <=> :tenantId AND rule_id = :ruleId
                            """)
                    .param("tenantId", tenantId).param("ruleId", rule.id())
                    .query(Integer.class).single();
            jdbc.sql("""
                            INSERT INTO document_number_rule_version
                              (tenant_id, rule_id, version_no, pattern, reset_cycle, timezone,
                               initial_value, step_value, max_value, allowed_variables,
                               status, created_at, updated_at)
                            VALUES
                              (:tenantId, :ruleId, :version, :pattern, :resetCycle, :timezone,
                               :initialValue, :stepValue, :maxValue, :allowedVariables,
                               'DRAFT', :now, :now)
                            """)
                    .param("tenantId", tenantId).param("ruleId", rule.id()).param("version", version)
                    .param("pattern", definition.pattern()).param("resetCycle", definition.resetCycle().name())
                    .param("timezone", definition.zoneId().getId()).param("initialValue", definition.initialValue())
                    .param("stepValue", definition.step()).param("maxValue", definition.maxValue())
                    .param("allowedVariables", String.join(",", definition.allowedVariables()))
                    .param("now", now).update();
            return getVersion(tenantId, definition.ruleCode(), version);
        }));
    }

    @Override
    public DocumentNumberRuleDraft saveStructuredDraft(
            String tenantId, DocumentNumberRule definition,
            SaveStructuredNumberingRuleDraftCommand source, Instant now) {
        return required(transactions.execute(status -> {
            DocumentNumberRuleDraft draft = saveDraft(tenantId, definition, now);
            long versionId = jdbc.sql("""
                            SELECT v.id
                            FROM document_number_rule r
                            JOIN document_number_rule_version v
                              ON v.tenant_id <=> r.tenant_id AND v.rule_id = r.id
                            WHERE r.tenant_id <=> :tenantId AND r.rule_code = :ruleCode
                              AND v.version_no = :version
                            FOR UPDATE
                            """)
                    .param("tenantId", tenantId).param("ruleCode", definition.ruleCode())
                    .param("version", draft.rule().version()).query(Long.class).single();
            jdbc.sql("""
                            UPDATE document_number_rule_version
                            SET encoding_mode = :encodingMode,
                                duplicate_policy = :duplicatePolicy,
                                gap_policy = :gapPolicy,
                                synchronization_policy = :synchronizationPolicy,
                                identifier_flag = :identifier
                            WHERE tenant_id <=> :tenantId AND id = :versionId
                            """)
                    .param("encodingMode", source.encodingMode().name())
                    .param("duplicatePolicy", source.duplicatePolicy().name())
                    .param("gapPolicy", source.gapPolicy().name())
                    .param("synchronizationPolicy", source.synchronizationPolicy().name())
                    .param("identifier", source.identifier())
                    .param("tenantId", tenantId).param("versionId", versionId).update();
            for (NumberingElementDefinition element : source.elements()) {
                insertElement(tenantId, versionId, element, now);
            }
            return getVersion(tenantId, definition.ruleCode(), draft.rule().version());
        }));
    }

    private void insertElement(
            String tenantId, long versionId, NumberingElementDefinition element, Instant now) {
        jdbc.sql("""
                        INSERT INTO document_number_rule_element
                          (tenant_id, rule_version_id, element_key, order_no, element_type,
                           literal_value, source_ref, format_pattern, element_length,
                           separator_before, separator_after, padding_direction, padding_char,
                           overflow_policy, default_value, sequence_partition_flag,
                           created_at, updated_at)
                        VALUES
                          (:tenantId, :versionId, :elementKey, :orderNo, :elementType,
                           :literalValue, :sourceRef, :formatPattern, :elementLength,
                           :separatorBefore, :separatorAfter, :paddingDirection, :paddingChar,
                           :overflowPolicy, :defaultValue, :partitionFlag, :now, :now)
                        """)
                .param("tenantId", tenantId).param("versionId", versionId)
                .param("elementKey", element.elementId()).param("orderNo", element.order())
                .param("elementType", element.type().name()).param("literalValue", element.literal())
                .param("sourceRef", element.sourceRef()).param("formatPattern", element.format())
                .param("elementLength", element.length())
                .param("separatorBefore", element.separatorBefore())
                .param("separatorAfter", element.separatorAfter())
                .param("paddingDirection", name(element.paddingDirection()))
                .param("paddingChar", element.paddingChar() == null ? null : element.paddingChar().toString())
                .param("overflowPolicy", name(element.overflowPolicy()))
                .param("defaultValue", element.defaultValue())
                .param("partitionFlag", element.includedInSequencePartition())
                .param("now", now).update();
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    @Override
    public DocumentNumberRuleDraft getVersion(String tenantId, String ruleCode, int version) {
        return jdbc.sql("""
                        SELECT r.rule_code, r.lock_version, r.status AS rule_status,
                               v.version_no, v.pattern, v.reset_cycle, v.timezone,
                               v.initial_value, v.step_value, v.max_value,
                               v.allowed_variables, v.status AS version_status
                        FROM document_number_rule r
                        JOIN document_number_rule_version v
                          ON v.tenant_id <=> r.tenant_id AND v.rule_id = r.id
                        WHERE r.tenant_id <=> :tenantId AND r.rule_code = :ruleCode
                          AND v.version_no = :version
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode).param("version", version)
                .query((rs, rowNum) -> new DocumentNumberRuleDraft(
                        new DocumentNumberRule(
                                tenantId, rs.getString("rule_code"), rs.getInt("version_no"),
                                rs.getString("pattern"), ResetCycle.valueOf(rs.getString("reset_cycle")),
                                ZoneId.of(rs.getString("timezone")), rs.getLong("initial_value"),
                                rs.getInt("step_value"), rs.getObject("max_value", Long.class),
                                variables(rs.getString("allowed_variables")),
                                "ENABLED".equals(rs.getString("rule_status"))
                                        && "PUBLISHED".equals(rs.getString("version_status"))),
                        rs.getLong("lock_version")))
                .optional().orElseThrow(() -> new IllegalArgumentException("rule version not found"));
    }

    @Override
    public StructuredNumberingRuleVersion getStructuredVersion(
            String tenantId, String ruleCode, int version) {
        StructuredRuleRow row = jdbc.sql("""
                        SELECT r.lock_version, r.rule_code, v.id AS version_id, v.version_lock,
                               v.version_no, v.status, v.pattern, v.encoding_mode,
                               v.duplicate_policy, v.gap_policy, v.synchronization_policy,
                               v.identifier_flag, v.reset_cycle, v.timezone,
                               v.initial_value, v.step_value, v.max_value
                        FROM document_number_rule r
                        JOIN document_number_rule_version v
                          ON v.tenant_id <=> r.tenant_id AND v.rule_id = r.id
                        WHERE r.tenant_id <=> :tenantId AND r.rule_code = :ruleCode
                          AND v.version_no = :version
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode).param("version", version)
                .query((rs, rowNum) -> new StructuredRuleRow(
                        rs.getLong("version_id"), rs.getString("rule_code"),
                        rs.getInt("version_no"), rs.getLong("lock_version"),
                        rs.getLong("version_lock"),
                        rs.getString("status"), rs.getString("pattern"),
                        EncodingMode.valueOf(rs.getString("encoding_mode")),
                        DuplicatePolicy.valueOf(rs.getString("duplicate_policy")),
                        GapPolicy.valueOf(rs.getString("gap_policy")),
                        NumberSynchronizationPolicy.valueOf(rs.getString("synchronization_policy")),
                        rs.getBoolean("identifier_flag"), rs.getString("reset_cycle"),
                        rs.getString("timezone"), rs.getLong("initial_value"),
                        rs.getInt("step_value"), rs.getObject("max_value", Long.class)))
                .optional().orElseThrow(() -> new IllegalArgumentException("rule version not found"));
        List<NumberingElementDefinition> elements = jdbc.sql("""
                        SELECT element_key, order_no, element_type, literal_value,
                               source_ref, format_pattern, element_length,
                               separator_before, separator_after, padding_direction,
                               padding_char, overflow_policy, default_value,
                               sequence_partition_flag
                        FROM document_number_rule_element
                        WHERE tenant_id <=> :tenantId AND rule_version_id = :versionId
                        ORDER BY order_no
                        """)
                .param("tenantId", tenantId).param("versionId", row.versionId())
                .query((rs, rowNum) -> new NumberingElementDefinition(
                        rs.getString("element_key"), rs.getInt("order_no"),
                        NumberingElementType.valueOf(rs.getString("element_type")),
                        rs.getString("literal_value"), rs.getString("source_ref"),
                        rs.getString("format_pattern"), rs.getObject("element_length", Integer.class),
                        rs.getString("separator_before"), rs.getString("separator_after"),
                        enumValue(PaddingDirection.class, rs.getString("padding_direction")),
                        character(rs.getString("padding_char")),
                        enumValue(OverflowPolicy.class, rs.getString("overflow_policy")),
                        rs.getString("default_value"), rs.getBoolean("sequence_partition_flag")))
                .list();
        return new StructuredNumberingRuleVersion(
                row.ruleCode(), row.version(), row.lockVersion(), row.versionLock(),
                row.status(), row.pattern(),
                row.encodingMode(), row.duplicatePolicy(), row.gapPolicy(),
                row.synchronizationPolicy(), row.identifier(), row.resetCycle(), row.timezone(),
                row.initialValue(), row.step(), row.maxValue(), elements);
    }

    @Override
    public StructuredNumberingRuleVersion updateStructuredDraft(
            String tenantId, DocumentNumberRule compiled,
            UpdateStructuredNumberingRuleDraftCommand command, Instant now) {
        return required(transactions.execute(status -> {
            Long versionId = jdbc.sql("""
                            SELECT v.id
                            FROM document_number_rule r
                            JOIN document_number_rule_version v
                              ON v.tenant_id <=> r.tenant_id AND v.rule_id = r.id
                            WHERE r.tenant_id <=> :tenantId AND r.rule_code = :ruleCode
                              AND v.version_no = :version AND v.status = 'DRAFT'
                              AND v.version_lock = :expectedVersionLock
                            FOR UPDATE
                            """)
                    .param("tenantId", tenantId).param("ruleCode", command.ruleCode())
                    .param("version", command.version())
                    .param("expectedVersionLock", command.expectedVersionLock())
                    .query(Long.class).optional()
                    .orElseThrow(() -> new IllegalStateException("draft version conflict or not editable"));
            SaveStructuredNumberingRuleDraftCommand source = command.definition();
            int updated = jdbc.sql("""
                            UPDATE document_number_rule_version
                            SET pattern = :pattern, reset_cycle = :resetCycle, timezone = :timezone,
                                initial_value = :initialValue, step_value = :stepValue,
                                max_value = :maxValue, allowed_variables = :allowedVariables,
                                encoding_mode = :encodingMode, duplicate_policy = :duplicatePolicy,
                                gap_policy = :gapPolicy, synchronization_policy = :synchronizationPolicy,
                                identifier_flag = :identifier, version_lock = version_lock + 1,
                                updated_at = :now
                            WHERE tenant_id <=> :tenantId AND id = :versionId
                              AND status = 'DRAFT' AND version_lock = :expectedVersionLock
                            """)
                    .param("pattern", compiled.pattern()).param("resetCycle", compiled.resetCycle().name())
                    .param("timezone", compiled.zoneId().getId()).param("initialValue", compiled.initialValue())
                    .param("stepValue", compiled.step()).param("maxValue", compiled.maxValue())
                    .param("allowedVariables", String.join(",", compiled.allowedVariables()))
                    .param("encodingMode", source.encodingMode().name())
                    .param("duplicatePolicy", source.duplicatePolicy().name())
                    .param("gapPolicy", source.gapPolicy().name())
                    .param("synchronizationPolicy", source.synchronizationPolicy().name())
                    .param("identifier", source.identifier()).param("now", now)
                    .param("tenantId", tenantId).param("versionId", versionId)
                    .param("expectedVersionLock", command.expectedVersionLock()).update();
            if (updated != 1) {
                throw new IllegalStateException("draft version conflict or not editable");
            }
            jdbc.sql("DELETE FROM document_number_rule_element WHERE tenant_id <=> :tenantId AND rule_version_id = :versionId")
                    .param("tenantId", tenantId).param("versionId", versionId).update();
            for (NumberingElementDefinition element : source.elements()) {
                insertElement(tenantId, versionId, element, now);
            }
            return getStructuredVersion(tenantId, command.ruleCode(), command.version());
        }));
    }

    @Override
    public List<NumberingRuleSummary> listRules(String tenantId, int offset, int limit) {
        return jdbc.sql("""
                        SELECT r.rule_code, r.status, r.lock_version, r.created_at, r.updated_at,
                               current_version.version_no AS current_version
                        FROM document_number_rule r
                        LEFT JOIN document_number_rule_version current_version
                          ON current_version.tenant_id <=> r.tenant_id
                         AND current_version.id = r.current_version_id
                        WHERE r.tenant_id <=> :tenantId
                        ORDER BY r.updated_at DESC, r.id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("tenantId", tenantId).param("limit", limit).param("offset", offset)
                .query((rs, rowNum) -> new NumberingRuleSummary(
                        rs.getString("rule_code"), rs.getString("status"),
                        rs.getObject("current_version", Integer.class), rs.getLong("lock_version"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant())).list();
    }

    @Override
    public List<NumberingRuleVersionSummary> listVersions(String tenantId, String ruleCode) {
        return jdbc.sql("""
                        SELECT v.version_no, v.status, v.version_lock, v.pattern,
                               v.encoding_mode, v.published_at, v.created_at, v.updated_at
                        FROM document_number_rule r
                        JOIN document_number_rule_version v
                          ON v.tenant_id <=> r.tenant_id AND v.rule_id = r.id
                        WHERE r.tenant_id <=> :tenantId AND r.rule_code = :ruleCode
                        ORDER BY v.version_no DESC
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode)
                .query((rs, rowNum) -> new NumberingRuleVersionSummary(
                        rs.getInt("version_no"), rs.getString("status"),
                        rs.getLong("version_lock"), rs.getString("pattern"),
                        EncodingMode.valueOf(rs.getString("encoding_mode")),
                        instant(rs.getTimestamp("published_at")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant())).list();
    }

    @Override
    public DocumentNumberRuleDraft publish(
            String tenantId, String ruleCode, int version, long expectedLockVersion, Instant now) {
        return required(transactions.execute(status -> {
            RuleRow rule = lockRule(tenantId, ruleCode);
            if (rule.lockVersion() != expectedLockVersion) {
                throw new IllegalStateException("rule publication version conflict");
            }
            Long targetId = jdbc.sql("""
                            SELECT id FROM document_number_rule_version
                            WHERE tenant_id <=> :tenantId AND rule_id = :ruleId
                              AND version_no = :version AND status = 'DRAFT'
                            """)
                    .param("tenantId", tenantId).param("ruleId", rule.id()).param("version", version)
                    .query(Long.class).optional()
                    .orElseThrow(() -> new IllegalStateException("only a draft version can be published"));
            if (rule.currentVersionId() != null) {
                jdbc.sql("""
                                UPDATE document_number_rule_version
                                SET status = 'RETIRED', updated_at = :now
                                WHERE tenant_id <=> :tenantId AND id = :currentVersionId
                                  AND status = 'PUBLISHED'
                                """)
                        .param("now", now).param("tenantId", tenantId)
                        .param("currentVersionId", rule.currentVersionId()).update();
            }
            jdbc.sql("""
                            UPDATE document_number_rule_version
                            SET status = 'PUBLISHED', published_at = :now, updated_at = :now
                            WHERE tenant_id <=> :tenantId AND id = :targetId AND status = 'DRAFT'
                            """)
                    .param("now", now).param("tenantId", tenantId).param("targetId", targetId).update();
            int updated = jdbc.sql("""
                            UPDATE document_number_rule
                            SET current_version_id = :targetId, status = 'ENABLED',
                                lock_version = lock_version + 1, updated_at = :now
                            WHERE tenant_id <=> :tenantId AND id = :ruleId
                              AND lock_version = :expectedLockVersion
                            """)
                    .param("targetId", targetId).param("now", now).param("tenantId", tenantId)
                    .param("ruleId", rule.id()).param("expectedLockVersion", expectedLockVersion)
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("rule publication version conflict");
            }
            return getVersion(tenantId, ruleCode, version);
        }));
    }

    @Override
    public void deleteDraft(String tenantId, String ruleCode, int version,
                            long expectedLockVersion, String reason, Instant now) {
        required(transactions.execute(status -> {
            RuleRow rule = lockRule(tenantId, ruleCode);
            if (rule.lockVersion() != expectedLockVersion) {
                throw new IllegalStateException("rule deletion version conflict");
            }
            Long versionId = jdbc.sql("""
                            SELECT id FROM document_number_rule_version
                            WHERE tenant_id <=> :tenantId AND rule_id = :ruleId
                              AND version_no = :version AND status = 'DRAFT'
                            FOR UPDATE
                            """).param("tenantId", tenantId).param("ruleId", rule.id())
                    .param("version", version).query(Long.class).optional()
                    .orElseThrow(() -> new IllegalStateException("only a draft version can be deleted"));
            jdbc.sql("DELETE FROM document_number_rule_element WHERE tenant_id <=> :tenantId AND rule_version_id = :versionId")
                    .param("tenantId", tenantId).param("versionId", versionId).update();
            jdbc.sql("DELETE FROM document_number_rule_version WHERE tenant_id <=> :tenantId AND id = :versionId AND status = 'DRAFT'")
                    .param("tenantId", tenantId).param("versionId", versionId).update();
            jdbc.sql("UPDATE document_number_rule SET lock_version = lock_version + 1, updated_at = :now WHERE tenant_id <=> :tenantId AND id = :ruleId AND lock_version = :lockVersion")
                    .param("now", now).param("tenantId", tenantId).param("ruleId", rule.id())
                    .param("lockVersion", expectedLockVersion).update();
            return Boolean.TRUE;
        }));
    }

    @Override
    public void retire(String tenantId, String ruleCode, int version,
                       long expectedLockVersion, String reason, Instant now) {
        required(transactions.execute(status -> {
            RuleRow rule = lockRule(tenantId, ruleCode);
            if (rule.lockVersion() != expectedLockVersion) {
                throw new IllegalStateException("rule retirement version conflict");
            }
            int retired = jdbc.sql("""
                            UPDATE document_number_rule_version
                            SET status = 'RETIRED', updated_at = :now
                            WHERE tenant_id <=> :tenantId AND rule_id = :ruleId
                              AND version_no = :version AND status = 'PUBLISHED'
                            """).param("now", now).param("tenantId", tenantId)
                    .param("ruleId", rule.id()).param("version", version).update();
            if (retired != 1) throw new IllegalStateException("only the published version can be retired");
            int updated = jdbc.sql("""
                            UPDATE document_number_rule
                            SET current_version_id = NULL, status = 'DISABLED',
                                lock_version = lock_version + 1, updated_at = :now
                            WHERE tenant_id <=> :tenantId AND id = :ruleId
                              AND current_version_id IS NOT NULL AND lock_version = :lockVersion
                            """).param("now", now).param("tenantId", tenantId)
                    .param("ruleId", rule.id()).param("lockVersion", expectedLockVersion).update();
            if (updated != 1) throw new IllegalStateException("rule retirement version conflict");
            return Boolean.TRUE;
        }));
    }

    private void ensureRule(String tenantId, String ruleCode, Instant now) {
        try {
            jdbc.sql("""
                            INSERT INTO document_number_rule
                              (tenant_id, rule_code, current_version_id, status,
                               lock_version, created_at, updated_at)
                            VALUES (:tenantId, :ruleCode, NULL, 'DISABLED', 0, :now, :now)
                            """)
                    .param("tenantId", tenantId).param("ruleCode", ruleCode).param("now", now).update();
        } catch (DuplicateKeyException ignored) {
            // Existing logical rule is the expected save-draft path.
        }
    }

    private RuleRow lockRule(String tenantId, String ruleCode) {
        return jdbc.sql("""
                        SELECT id, current_version_id, lock_version
                        FROM document_number_rule
                        WHERE tenant_id <=> :tenantId AND rule_code = :ruleCode
                        FOR UPDATE
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode)
                .query((rs, rowNum) -> new RuleRow(
                        rs.getLong("id"), rs.getObject("current_version_id", Long.class),
                        rs.getLong("lock_version")))
                .optional().orElseThrow(() -> new IllegalArgumentException("document number rule not found"));
    }

    private static Set<String> variables(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(item -> !item.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static <T> T required(T value) {
        if (value == null) {
            throw new IllegalStateException("rule administration transaction returned no result");
        }
        return value;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    private static Character character(String value) {
        return value == null || value.isEmpty() ? null : value.charAt(0);
    }

    private static Instant instant(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private record RuleRow(long id, Long currentVersionId, long lockVersion) {
    }

    private record StructuredRuleRow(
            long versionId, String ruleCode, int version, long lockVersion, long versionLock,
            String status, String pattern, EncodingMode encodingMode,
            DuplicatePolicy duplicatePolicy, GapPolicy gapPolicy,
            NumberSynchronizationPolicy synchronizationPolicy, boolean identifier,
            String resetCycle, String timezone, long initialValue, int step, Long maxValue) {
    }
}
