package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NumberingRuleControllerTest {

    @Test
    void mapsManagementRequestsToAdministrationPort() throws Exception {
        RecordingFacade facade = new RecordingFacade();
        NumberingRuleController controller = new NumberingRuleController(facade);

        var draft = controller.saveDraft(new NumberingRuleController.SaveDraftRequest(
                "PO", "PO-{seq:4}", "DAY", "UTC", 1, 1,
                null, Set.of())).getBody();
        assertEquals("PO", draft.ruleCode());

        var structured = controller.saveStructuredDraft(structuredRequest()).getBody();
        assertEquals("SO", structured.ruleCode());

        var detail = controller.getStructuredVersion("SO", 1).getBody();
        assertEquals("SO-{seq:6}", detail.compiledPattern());

        controller.updateStructuredDraft("SO", 1, 0, structuredRequest());

        controller.copyVersionToDraft("SO", 1);

        controller.listRules(0, 50);
        controller.listVersions("SO");

        var preview = controller.preview("PO", 1,
                new NumberingRuleController.PreviewRequest(42, Map.of(), Instant.EPOCH)).getBody();
        assertEquals("PO-0042", preview.value());
        assertEquals("SO-000042", controller.previewDetailed("SO", 1,
                new NumberingRuleController.PreviewRequest(42, Map.of(), Instant.EPOCH))
                .getBody().value());

        controller.publish("PO", 1, new NumberingRuleController.PublishRequest(0));
    }

    private static Map<String,Object> structuredRequest() {
        return Map.ofEntries(Map.entry("ruleCode","SO"),Map.entry("encodingMode","AUTO"),Map.entry("duplicatePolicy","REJECT"),Map.entry("gapPolicy","ALLOW_WITH_AUDIT"),Map.entry("synchronizationPolicy","SNAPSHOT_ON_GENERATE"),Map.entry("identifier",true),Map.entry("resetCycle","DAY"),Map.entry("timezone","UTC"),Map.entry("initialValue",1),Map.entry("step",1),Map.entry("elements",List.of(Map.of("elementId","sequence","order",0,"type","SEQUENCE","length",6,"paddingDirection","LEFT","paddingChar","0","overflowPolicy","REJECT","includedInSequencePartition",false))));
    }
    private static SaveStructuredNumberingRuleDraftCommand structuredCommand() {
        return new SaveStructuredNumberingRuleDraftCommand(
                "SO", EncodingMode.AUTO, DuplicatePolicy.REJECT,
                GapPolicy.ALLOW_WITH_AUDIT, NumberSynchronizationPolicy.SNAPSHOT_ON_GENERATE,
                true, "DAY", "UTC", 1, 1, null, List.of(
                new NumberingElementDefinition(
                        "sequence", 0, NumberingElementType.SEQUENCE,
                        null, null, null, 6, null, null,
                        PaddingDirection.LEFT, '0', OverflowPolicy.REJECT, null, false)));
    }

    private static final class RecordingFacade implements NumberingRuleAdministrationFacade {
        @Override
        public NumberingRuleDraftResult saveDraft(SaveNumberingRuleDraftCommand command) {
            return new NumberingRuleDraftResult(command.ruleCode(), 1, 0);
        }

        @Override
        public NumberingRuleDraftResult saveStructuredDraft(SaveStructuredNumberingRuleDraftCommand command) {
            return new NumberingRuleDraftResult(command.ruleCode(), 1, 0);
        }

        @Override
        public StructuredNumberingRuleVersion getStructuredVersion(String ruleCode, int version) {
            return new StructuredNumberingRuleVersion(
                    ruleCode, version, 0, 0, "DRAFT", "SO-{seq:6}", EncodingMode.AUTO,
                    DuplicatePolicy.REJECT, GapPolicy.ALLOW_WITH_AUDIT,
                    NumberSynchronizationPolicy.SNAPSHOT_ON_GENERATE, true,
                    "DAY", "UTC", 1, 1, null, structuredCommand().elements());
        }

        @Override
        public StructuredNumberingRuleVersion updateStructuredDraft(
                UpdateStructuredNumberingRuleDraftCommand command) {
            return getStructuredVersion(command.ruleCode(), command.version());
        }

        @Override
        public NumberingRuleDraftResult copyVersionToDraft(CopyNumberingRuleVersionCommand command) {
            return new NumberingRuleDraftResult(command.ruleCode(), command.sourceVersion() + 1, 0);
        }

        @Override
        public List<NumberingRuleSummary> listRules(int offset, int limit) {
            return List.of();
        }

        @Override
        public List<NumberingRuleVersionSummary> listVersions(String ruleCode) {
            return List.of();
        }

        @Override
        public String preview(PreviewNumberingRuleCommand command) {
            return "PO-0042";
        }

        @Override
        public DetailedNumberingRulePreview previewDetailed(PreviewNumberingRuleCommand command) {
            return new DetailedNumberingRulePreview(
                    "SO-000042", "SO-{seq:6}", command.sampleSequence(), command.at(),
                    "UTC", 9, List.of(), List.of());
        }

        @Override
        public NumberingRuleDraftResult publish(PublishNumberingRuleCommand command) {
            return new NumberingRuleDraftResult(command.ruleCode(), command.version(), 1);
        }
    }
}
