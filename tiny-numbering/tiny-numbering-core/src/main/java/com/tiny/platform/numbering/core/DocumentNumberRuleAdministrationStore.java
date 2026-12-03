package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.SaveStructuredNumberingRuleDraftCommand;
import com.tiny.platform.numbering.api.StructuredNumberingRuleVersion;
import com.tiny.platform.numbering.api.UpdateStructuredNumberingRuleDraftCommand;
import com.tiny.platform.numbering.api.NumberingRuleSummary;
import com.tiny.platform.numbering.api.NumberingRuleVersionSummary;

import java.time.Instant;
import java.util.List;

public interface DocumentNumberRuleAdministrationStore {

    DocumentNumberRuleDraft saveDraft(String tenantId, DocumentNumberRule definition, Instant now);

    default DocumentNumberRuleDraft saveStructuredDraft(
            String tenantId, DocumentNumberRule definition,
            SaveStructuredNumberingRuleDraftCommand source, Instant now) {
        throw new UnsupportedOperationException("structured rule persistence is not configured");
    }

    default StructuredNumberingRuleVersion getStructuredVersion(
            String tenantId, String ruleCode, int version) {
        throw new UnsupportedOperationException("structured rule queries are not configured");
    }

    default StructuredNumberingRuleVersion updateStructuredDraft(
            String tenantId, DocumentNumberRule compiled,
            UpdateStructuredNumberingRuleDraftCommand command, Instant now) {
        throw new UnsupportedOperationException("structured draft editing is not configured");
    }

    default List<NumberingRuleSummary> listRules(String tenantId, int offset, int limit) {
        throw new UnsupportedOperationException("rule listing is not configured");
    }

    default List<NumberingRuleVersionSummary> listVersions(String tenantId, String ruleCode) {
        throw new UnsupportedOperationException("rule version listing is not configured");
    }

    DocumentNumberRuleDraft getVersion(String tenantId, String ruleCode, int version);

    DocumentNumberRuleDraft publish(
            String tenantId, String ruleCode, int version, long expectedLockVersion, Instant now);

    default void deleteDraft(String tenantId, String ruleCode, int version,
                             long expectedLockVersion, String reason, Instant now) {
        throw new UnsupportedOperationException("draft deletion is not configured");
    }

    default void retire(String tenantId, String ruleCode, int version,
                        long expectedLockVersion, String reason, Instant now) {
        throw new UnsupportedOperationException("rule retirement is not configured");
    }
}
