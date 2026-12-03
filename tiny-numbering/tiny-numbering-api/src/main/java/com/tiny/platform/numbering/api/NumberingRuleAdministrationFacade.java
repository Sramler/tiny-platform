package com.tiny.platform.numbering.api;

import java.util.List;

public interface NumberingRuleAdministrationFacade {

    NumberingRuleDraftResult saveDraft(SaveNumberingRuleDraftCommand command);

    NumberingRuleDraftResult saveStructuredDraft(SaveStructuredNumberingRuleDraftCommand command);

    StructuredNumberingRuleVersion getStructuredVersion(String ruleCode, int version);

    StructuredNumberingRuleVersion updateStructuredDraft(
            UpdateStructuredNumberingRuleDraftCommand command);

    NumberingRuleDraftResult copyVersionToDraft(CopyNumberingRuleVersionCommand command);

    List<NumberingRuleSummary> listRules(int offset, int limit);

    List<NumberingRuleVersionSummary> listVersions(String ruleCode);

    default List<RuleAdministrationAuditRecord> listAudits(
            String ruleCode, String action, int limit, long afterId) {
        throw new UnsupportedOperationException("rule audit query is not configured");
    }

    String preview(PreviewNumberingRuleCommand command);

    DetailedNumberingRulePreview previewDetailed(PreviewNumberingRuleCommand command);

    NumberingRuleDraftResult publish(PublishNumberingRuleCommand command);

    default long schedulePublication(ScheduleRulePublicationCommand command) {
        throw new UnsupportedOperationException("publication scheduling is not configured");
    }

    default void deleteDraft(RuleLifecycleCommand command) {
        throw new UnsupportedOperationException("draft deletion is not configured");
    }

    default void retire(RuleLifecycleCommand command) {
        throw new UnsupportedOperationException("rule retirement is not configured");
    }
}
