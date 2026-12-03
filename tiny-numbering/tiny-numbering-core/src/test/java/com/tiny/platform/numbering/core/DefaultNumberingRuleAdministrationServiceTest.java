package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.*;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DefaultNumberingRuleAdministrationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T10:00:00Z");

    @Test
    void savesPreviewsAndPublishesTenantDraft() {
        RecordingStore store = new RecordingStore();
        var service = new DefaultNumberingRuleAdministrationService(
                () -> "tenant-a", store, Clock.fixed(NOW, ZoneOffset.UTC));

        NumberingRuleDraftResult draft = service.saveDraft(
                new SaveNumberingRuleDraftCommand(
                        "PO", "PO-{date:yyyyMMdd}-{org}-{seq:4}", "DAY", "UTC",
                        1, 1, null, Set.of("org")));
        assertEquals(1, draft.version());
        assertEquals("tenant-a", store.tenantId);
        assertEquals("PO-20260827-HZ-0042", service.preview(
                new PreviewNumberingRuleCommand(
                        "PO", 1, 42, Map.of("org", "HZ"), NOW)));

        NumberingRuleDraftResult published = service.publish(
                new PublishNumberingRuleCommand("PO", 1, 0));
        assertEquals(1, published.lockVersion());
        assertThrows(IllegalStateException.class, () -> service.publish(
                new PublishNumberingRuleCommand("PO", 1, 0)));
    }

    @Test
    void rejectsUnknownTemplateVariablesBeforePersisting() {
        RecordingStore store = new RecordingStore();
        var service = new DefaultNumberingRuleAdministrationService(
                () -> "tenant-a", store, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThrows(IllegalArgumentException.class, () -> service.saveDraft(
                new SaveNumberingRuleDraftCommand(
                        "PO", "PO-{unknown}-{seq:4}", "DAY", "UTC",
                        1, 1, null, Set.of())));
        assertEquals(0, store.saveCount);
    }

    @Test
    void compilesAndPersistsStructuredSourceDefinition() {
        RecordingStore store = new RecordingStore();
        var service = new DefaultNumberingRuleAdministrationService(
                () -> "tenant-a", store, Clock.fixed(NOW, ZoneOffset.UTC));
        var elements = List.of(
                new NumberingElementDefinition(
                        "prefix", 0, NumberingElementType.CONSTANT, "PO", null, null,
                        null, null, "-", PaddingDirection.NONE, null,
                        OverflowPolicy.REJECT, null, false),
                new NumberingElementDefinition(
                        "sequence", 1, NumberingElementType.CHAR_SEQUENCE, null, null, null,
                        3, null, null, PaddingDirection.NONE, null,
                        OverflowPolicy.REJECT, null, false));
        SaveStructuredNumberingRuleDraftCommand command = new SaveStructuredNumberingRuleDraftCommand(
                "PO", EncodingMode.AUTO, DuplicatePolicy.REJECT, GapPolicy.DETECT_AND_ALERT,
                NumberSynchronizationPolicy.SNAPSHOT_ON_GENERATE, true,
                "NEVER", "UTC", 1, 1, null, elements);

        service.saveStructuredDraft(command);

        assertEquals("PO-{cseq:3:A:ABCDEFGHIJKLMNOPQRSTUVWXYZ:FIXED:NONE:48}", store.rule.pattern());
        assertEquals(command, store.structuredSource);
    }

    @Test
    void recordsRuleMutationAndPreviewAudit() {
        RecordingStore store = new RecordingStore();
        java.util.ArrayList<String> actions = new java.util.ArrayList<>();
        RuleAdministrationAuditStore audits = (tenantId, ruleCode, version, action,
                reason, before, after, now) -> actions.add(action);
        var service = new DefaultNumberingRuleAdministrationService(
                () -> "tenant-a", store, Clock.fixed(NOW, ZoneOffset.UTC), null,
                audits, DocumentNumberTransactionExecutor.passthrough());

        service.saveDraft(new SaveNumberingRuleDraftCommand(
                "PO", "PO-{seq:4}", "NEVER", "UTC", 1, 1, null, Set.of()));
        service.preview(new PreviewNumberingRuleCommand("PO", 1, 7, Map.of(), NOW));
        service.publish(new PublishNumberingRuleCommand("PO", 1, 0));

        assertEquals(List.of("CREATE_DRAFT", "PREVIEW", "PUBLISH"), actions);
    }

    @Test
    void managesPlatformTemplateButRejectsScheduledPlatformPublication() {
        RecordingStore store = new RecordingStore();
        ScheduledRulePublicationStore schedules = new ScheduledRulePublicationStore() {
            @Override public long schedule(String tenantId, String ruleCode, int version,
                    long expectedLockVersion, Instant publishAt, Instant now) { return 1; }
            @Override public java.util.Optional<ScheduledPublication> claimDue(
                    Instant now, Instant leaseUntil) { return java.util.Optional.empty(); }
            @Override public void complete(ScheduledPublication task, Instant now) { }
            @Override public void fail(ScheduledPublication task, String error, Instant now) { }
        };
        var service = new DefaultNumberingRuleAdministrationService(
                () -> null, store, Clock.fixed(NOW, ZoneOffset.UTC), schedules);

        service.saveDraft(new SaveNumberingRuleDraftCommand(
                "PO_TEMPLATE", "PO-{seq:4}", "NEVER", "UTC", 1, 1, null, Set.of()));
        service.publish(new PublishNumberingRuleCommand("PO_TEMPLATE", 1, 0));

        assertEquals(null, store.tenantId);
        assertThrows(IllegalStateException.class, () -> service.schedulePublication(
                new ScheduleRulePublicationCommand("PO_TEMPLATE", 1, 1, NOW.plusSeconds(60))));
    }

    private static final class RecordingStore implements DocumentNumberRuleAdministrationStore {
        private String tenantId;
        private DocumentNumberRule rule;
        private long lockVersion;
        private int saveCount;
        private SaveStructuredNumberingRuleDraftCommand structuredSource;

        @Override
        public DocumentNumberRuleDraft saveDraft(
                String tenantId, DocumentNumberRule definition, Instant now) {
            this.tenantId = tenantId;
            this.rule = new DocumentNumberRule(
                    tenantId, definition.ruleCode(), 1, definition.pattern(), definition.resetCycle(),
                    definition.zoneId(), definition.initialValue(), definition.step(),
                    definition.maxValue(), definition.allowedVariables(), false);
            saveCount++;
            return new DocumentNumberRuleDraft(rule, lockVersion);
        }

        @Override
        public DocumentNumberRuleDraft saveStructuredDraft(
                String tenantId, DocumentNumberRule definition,
                SaveStructuredNumberingRuleDraftCommand source, Instant now) {
            structuredSource = source;
            return saveDraft(tenantId, definition, now);
        }

        @Override
        public DocumentNumberRuleDraft getVersion(String tenantId, String ruleCode, int version) {
            return new DocumentNumberRuleDraft(rule, lockVersion);
        }

        @Override
        public StructuredNumberingRuleVersion getStructuredVersion(
                String tenantId, String ruleCode, int version) {
            return new StructuredNumberingRuleVersion(
                    ruleCode, version, lockVersion, 0, "DRAFT", rule.pattern(), EncodingMode.AUTO,
                    DuplicatePolicy.REJECT, GapPolicy.ALLOW_WITH_AUDIT,
                    NumberSynchronizationPolicy.SNAPSHOT_ON_GENERATE, true,
                    rule.resetCycle().name(), rule.zoneId().getId(), rule.initialValue(),
                    rule.step(), rule.maxValue(), List.of());
        }

        @Override
        public DocumentNumberRuleDraft publish(
                String tenantId, String ruleCode, int version,
                long expectedLockVersion, Instant now) {
            if (expectedLockVersion != lockVersion) {
                throw new IllegalStateException("rule publication version conflict");
            }
            lockVersion++;
            rule = new DocumentNumberRule(
                    tenantId, rule.ruleCode(), rule.version(), rule.pattern(), rule.resetCycle(),
                    rule.zoneId(), rule.initialValue(), rule.step(), rule.maxValue(),
                    rule.allowedVariables(), true);
            return new DocumentNumberRuleDraft(rule, lockVersion);
        }
    }
}
