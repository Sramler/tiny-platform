package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;

public final class DefaultNumberingRuleAdministrationService
        implements NumberingRuleAdministrationFacade {

    private final CurrentTenantProvider tenantProvider;
    private final DocumentNumberRuleAdministrationStore store;
    private final DocumentNumberRenderer renderer = new DocumentNumberRenderer();
    private final StructuredNumberingRuleCompiler structuredCompiler = new StructuredNumberingRuleCompiler();
    private final Clock clock;
    private final ScheduledRulePublicationStore schedules;
    private final RuleAdministrationAuditStore audits;
    private final DocumentNumberTransactionExecutor transactions;
    private final NumberingQuotaGuard quotaGuard;

    public DefaultNumberingRuleAdministrationService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleAdministrationStore store,
            Clock clock) {
        this(tenantProvider, store, clock, null, RuleAdministrationAuditStore.noop(),
                DocumentNumberTransactionExecutor.passthrough(), NumberingQuotaGuard.unlimited());
    }

    public DefaultNumberingRuleAdministrationService(
            CurrentTenantProvider tenantProvider, DocumentNumberRuleAdministrationStore store,
            Clock clock, ScheduledRulePublicationStore schedules) {
        this(tenantProvider, store, clock, schedules, RuleAdministrationAuditStore.noop(),
                DocumentNumberTransactionExecutor.passthrough(), NumberingQuotaGuard.unlimited());
    }

    public DefaultNumberingRuleAdministrationService(
            CurrentTenantProvider tenantProvider, DocumentNumberRuleAdministrationStore store,
            Clock clock, ScheduledRulePublicationStore schedules,
            RuleAdministrationAuditStore audits, DocumentNumberTransactionExecutor transactions) {
        this(tenantProvider, store, clock, schedules, audits, transactions, NumberingQuotaGuard.unlimited());
    }

    public DefaultNumberingRuleAdministrationService(
            CurrentTenantProvider tenantProvider, DocumentNumberRuleAdministrationStore store,
            Clock clock, ScheduledRulePublicationStore schedules,
            RuleAdministrationAuditStore audits, DocumentNumberTransactionExecutor transactions,
            NumberingQuotaGuard quotaGuard) {
        this.tenantProvider = Objects.requireNonNull(tenantProvider, "tenantProvider");
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.schedules = schedules;
        this.audits = Objects.requireNonNull(audits, "audits");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.quotaGuard = Objects.requireNonNull(quotaGuard, "quotaGuard");
    }

    @Override
    public NumberingRuleDraftResult saveDraft(SaveNumberingRuleDraftCommand command) {
        Objects.requireNonNull(command, "command");
        String tenantId = tenantProvider.currentTenantId();
        DocumentNumberRule definition = definition(tenantId, command);
        validateRenderability(definition);
        return transactions.required(() -> {
            Instant now = clock.instant();
            quotaGuard.assertCanCreateRule(tenantId, command.ruleCode(), now);
            DocumentNumberRuleDraft saved = store.saveDraft(tenantId, definition, now);
            audits.record(tenantId, command.ruleCode(), saved.rule().version(), "CREATE_DRAFT",
                    "draft created", null, saved.toString(), now);
            return result(saved);
        });
    }

    @Override
    public NumberingRuleDraftResult saveStructuredDraft(SaveStructuredNumberingRuleDraftCommand command) {
        Objects.requireNonNull(command, "command");
        CompiledNumberingRule compiled = structuredCompiler.compile(command);
        String tenantId = tenantProvider.currentTenantId();
        DocumentNumberRule definition = definition(tenantId, new SaveNumberingRuleDraftCommand(
                command.ruleCode(), compiled.pattern(), command.resetCycle(), command.timezone(),
                command.initialValue(), command.step(), command.maxValue(), compiled.allowedVariables()));
        validateRenderability(definition);
        return transactions.required(() -> {
            Instant now = clock.instant();
            quotaGuard.assertCanCreateRule(tenantId, command.ruleCode(), now);
            DocumentNumberRuleDraft saved = store.saveStructuredDraft(tenantId, definition, command, now);
            audits.record(tenantId, command.ruleCode(), saved.rule().version(), "CREATE_STRUCTURED_DRAFT",
                    "structured draft created", null, command.toString(), now);
            return result(saved);
        });
    }

    @Override
    public StructuredNumberingRuleVersion getStructuredVersion(String ruleCode, int version) {
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        return store.getStructuredVersion(
                tenantProvider.currentTenantId(), requiredText(ruleCode, "ruleCode"), version);
    }

    @Override
    public StructuredNumberingRuleVersion updateStructuredDraft(
            UpdateStructuredNumberingRuleDraftCommand command) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(command.definition(), "definition");
        if (command.version() < 1 || command.expectedVersionLock() < 0
                || !Objects.equals(command.ruleCode(), command.definition().ruleCode())) {
            throw new IllegalArgumentException("invalid structured draft update identity");
        }
        CompiledNumberingRule compiled = structuredCompiler.compile(command.definition());
        String tenantId = tenantProvider.currentTenantId();
        DocumentNumberRule definition = definition(tenantId, new SaveNumberingRuleDraftCommand(
                command.ruleCode(), compiled.pattern(), command.definition().resetCycle(),
                command.definition().timezone(), command.definition().initialValue(),
                command.definition().step(), command.definition().maxValue(),
                compiled.allowedVariables()));
        validateRenderability(definition);
        return transactions.required(() -> {
            Instant now = clock.instant();
            String before = store.getStructuredVersion(tenantId, command.ruleCode(), command.version()).toString();
            var updated = store.updateStructuredDraft(tenantId, definition, command, now);
            audits.record(tenantId, command.ruleCode(), command.version(), "UPDATE_DRAFT",
                    "structured draft updated", before, updated.toString(), now);
            return updated;
        });
    }

    @Override
    public NumberingRuleDraftResult copyVersionToDraft(CopyNumberingRuleVersionCommand command) {
        Objects.requireNonNull(command, "command");
        return transactions.required(() -> {
            StructuredNumberingRuleVersion source = getStructuredVersion(
                    command.ruleCode(), command.sourceVersion());
            NumberingRuleDraftResult copied = saveStructuredDraft(new SaveStructuredNumberingRuleDraftCommand(
                    source.ruleCode(), source.encodingMode(), source.duplicatePolicy(),
                    source.gapPolicy(), source.synchronizationPolicy(), source.identifier(),
                    source.resetCycle(), source.timezone(), source.initialValue(), source.step(),
                    source.maxValue(), source.elements()));
            audits.record(tenantProvider.currentTenantId(), command.ruleCode(), copied.version(),
                    "COPY_TO_DRAFT", "copied from version " + command.sourceVersion(),
                    source.toString(), copied.toString(), clock.instant());
            return copied;
        });
    }

    @Override
    public List<NumberingRuleSummary> listRules(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 200) {
            throw new IllegalArgumentException("invalid rule page");
        }
        return store.listRules(tenantProvider.currentTenantId(), offset, limit);
    }

    @Override
    public List<NumberingRuleVersionSummary> listVersions(String ruleCode) {
        return store.listVersions(
                tenantProvider.currentTenantId(), requiredText(ruleCode, "ruleCode"));
    }

    @Override
    public List<RuleAdministrationAuditRecord> listAudits(
            String ruleCode, String action, int limit, long afterId) {
        if (limit < 1 || limit > 200 || afterId < 0) throw new IllegalArgumentException("invalid audit page");
        return audits.list(tenantProvider.currentTenantId(), ruleCode, action, limit, afterId);
    }

    @Override
    public String preview(PreviewNumberingRuleCommand command) {
        Objects.requireNonNull(command, "command");
        if (command.version() < 1 || command.sampleSequence() < 0) {
            throw new IllegalArgumentException("version and sampleSequence must be valid");
        }
        DocumentNumberRuleDraft draft = store.getVersion(
                tenantProvider.currentTenantId(), requiredText(command.ruleCode(), "ruleCode"),
                command.version());
        Instant at = command.at() == null ? clock.instant() : command.at();
        String value = renderer.render(draft.rule(), command.variables(), command.sampleSequence(), at);
        audits.record(tenantProvider.currentTenantId(), command.ruleCode(), command.version(),
                "PREVIEW", "rule previewed", null, value, clock.instant());
        return value;
    }

    @Override
    public DetailedNumberingRulePreview previewDetailed(PreviewNumberingRuleCommand command) {
        Objects.requireNonNull(command, "command");
        if (command.version() < 1 || command.sampleSequence() < 0) {
            throw new IllegalArgumentException("version and sampleSequence must be valid");
        }
        StructuredNumberingRuleVersion source = getStructuredVersion(
                command.ruleCode(), command.version());
        Instant at = command.at() == null ? clock.instant() : command.at();
        HashMap<String, String> variables = new HashMap<>(command.variables());
        List<String> missing = source.elements().stream()
                .filter(element -> element.type() == NumberingElementType.ATTRIBUTE)
                .map(NumberingElementDefinition::sourceRef)
                .filter(variable -> !variables.containsKey(variable))
                .distinct().sorted().toList();
        missing.forEach(variable -> variables.put(variable, "_MISSING_"));
        DocumentNumberRule runtimeRule = new DocumentNumberRule(
                tenantProvider.currentTenantId(), source.ruleCode(), source.version(),
                source.compiledPattern(), ResetCycle.valueOf(source.resetCycle()),
                ZoneId.of(source.timezone()), source.initialValue(), source.step(),
                source.maxValue(), variables.keySet(), false);
        String value = renderer.render(runtimeRule, variables, command.sampleSequence(), at);
        List<NumberingElementPreview> elementResults = new ArrayList<>();
        int cursor = 0;
        for (NumberingElementDefinition element : source.elements()) {
            CompiledNumberingRule compiledElement = structuredCompiler.compile(
                    new SaveStructuredNumberingRuleDraftCommand(
                            source.ruleCode(), source.encodingMode(), source.duplicatePolicy(),
                            source.gapPolicy(), source.synchronizationPolicy(), source.identifier(),
                            source.resetCycle(), source.timezone(), source.initialValue(), source.step(),
                            source.maxValue(), List.of(element)));
            DocumentNumberRule elementRule = new DocumentNumberRule(
                    runtimeRule.tenantId(), runtimeRule.ruleCode(), runtimeRule.version(),
                    compiledElement.pattern(), runtimeRule.resetCycle(), runtimeRule.zoneId(),
                    runtimeRule.initialValue(), runtimeRule.step(), runtimeRule.maxValue(),
                    compiledElement.allowedVariables(), false);
            String rendered = renderer.render(elementRule, variables, command.sampleSequence(), at);
            String sourceValue = element.type() == NumberingElementType.ATTRIBUTE
                    ? command.variables().get(element.sourceRef()) : null;
            elementResults.add(new NumberingElementPreview(
                    element.elementId(), element.type(), sourceValue, rendered,
                    cursor, cursor + rendered.length()));
            cursor += rendered.length();
        }
        DetailedNumberingRulePreview preview = new DetailedNumberingRulePreview(
                value, source.compiledPattern(), command.sampleSequence(), at,
                source.timezone(), value.length(), missing, elementResults);
        audits.record(tenantProvider.currentTenantId(), command.ruleCode(), command.version(),
                "DETAILED_PREVIEW", "detailed rule previewed", null, preview.toString(), clock.instant());
        return preview;
    }

    @Override
    public NumberingRuleDraftResult publish(PublishNumberingRuleCommand command) {
        Objects.requireNonNull(command, "command");
        if (command.version() < 1 || command.expectedLockVersion() < 0) {
            throw new IllegalArgumentException("version and expectedLockVersion must be valid");
        }
        String tenantId = tenantProvider.currentTenantId();
        String ruleCode = requiredText(command.ruleCode(), "ruleCode");
        DocumentNumberRuleDraft stored = store.getVersion(tenantId, ruleCode, command.version());
        validateRenderability(stored.rule());
        StructuredNumberingRuleVersion structured = store.getStructuredVersion(
                tenantId, ruleCode, command.version());
        if (!structured.elements().isEmpty()) {
            CompiledNumberingRule recompiled = structuredCompiler.compile(
                    new SaveStructuredNumberingRuleDraftCommand(
                            structured.ruleCode(), structured.encodingMode(),
                            structured.duplicatePolicy(), structured.gapPolicy(),
                            structured.synchronizationPolicy(), structured.identifier(),
                            structured.resetCycle(), structured.timezone(), structured.initialValue(),
                            structured.step(), structured.maxValue(), structured.elements()));
            if (!recompiled.pattern().equals(structured.compiledPattern())) {
                throw new IllegalStateException("structured rule compiled pattern drift");
            }
        }
        return transactions.required(() -> {
            Instant now = clock.instant();
            String before = stored.toString();
            DocumentNumberRuleDraft published = store.publish(
                    tenantId, ruleCode, command.version(), command.expectedLockVersion(), now);
            audits.record(tenantId, ruleCode, command.version(), "PUBLISH",
                    "rule published", before, published.toString(), now);
            return result(published);
        });
    }

    @Override
    public long schedulePublication(ScheduleRulePublicationCommand command) {
        Objects.requireNonNull(command, "command");
        if (schedules == null) throw new UnsupportedOperationException("publication scheduling is not configured");
        if (command.version() < 1 || command.expectedLockVersion() < 0
                || command.publishAt() == null || !command.publishAt().isAfter(clock.instant())) {
            throw new IllegalArgumentException("invalid scheduled publication");
        }
        String tenantId = tenantProvider.currentTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("platform numbering templates must be published immediately");
        }
        String ruleCode = requiredText(command.ruleCode(), "ruleCode");
        DocumentNumberRuleDraft draft = store.getVersion(tenantId, ruleCode, command.version());
        validateRenderability(draft.rule());
        return transactions.required(() -> {
            Instant now = clock.instant();
            long id = schedules.schedule(tenantId, ruleCode, command.version(),
                    command.expectedLockVersion(), command.publishAt(), now);
            audits.record(tenantId, ruleCode, command.version(), "SCHEDULE_PUBLICATION",
                    "publication scheduled", null, command.toString(), now);
            return id;
        });
    }

    @Override
    public void deleteDraft(RuleLifecycleCommand command) {
        validateLifecycle(command);
        String tenantId = tenantProvider.currentTenantId();
        transactions.required(() -> {
            Instant now = clock.instant();
            String before = store.getStructuredVersion(tenantId, command.ruleCode(), command.version()).toString();
            store.deleteDraft(tenantId, command.ruleCode(), command.version(),
                    command.expectedLockVersion(), command.reason(), now);
            audits.record(tenantId, command.ruleCode(), command.version(), "DELETE_DRAFT",
                    command.reason(), before, null, now);
            return null;
        });
    }

    @Override
    public void retire(RuleLifecycleCommand command) {
        validateLifecycle(command);
        String tenantId = tenantProvider.currentTenantId();
        transactions.required(() -> {
            Instant now = clock.instant();
            String before = store.getStructuredVersion(tenantId, command.ruleCode(), command.version()).toString();
            store.retire(tenantId, command.ruleCode(), command.version(),
                    command.expectedLockVersion(), command.reason(), now);
            audits.record(tenantId, command.ruleCode(), command.version(), "RETIRE",
                    command.reason(), before, null, now);
            return null;
        });
    }

    private static void validateLifecycle(RuleLifecycleCommand command) {
        Objects.requireNonNull(command, "command");
        requiredText(command.ruleCode(), "ruleCode");
        requiredText(command.reason(), "reason");
        if (command.version() < 1 || command.expectedLockVersion() < 0) {
            throw new IllegalArgumentException("invalid rule lifecycle identity");
        }
    }

    private DocumentNumberRule definition(
            String tenantId, SaveNumberingRuleDraftCommand command) {
        String ruleCode = requiredText(command.ruleCode(), "ruleCode");
        String pattern = requiredText(command.pattern(), "pattern");
        if (pattern.length() > 256) {
            throw new IllegalArgumentException("pattern is too long");
        }
        ResetCycle resetCycle;
        ZoneId zoneId;
        try {
            resetCycle = ResetCycle.valueOf(requiredText(command.resetCycle(), "resetCycle"));
            zoneId = ZoneId.of(requiredText(command.timezone(), "timezone"));
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("invalid resetCycle or timezone", exception);
        }
        return new DocumentNumberRule(
                tenantId, ruleCode, 1, pattern, resetCycle, zoneId,
                command.initialValue(), command.step(), command.maxValue(),
                command.allowedVariables(), false);
    }

    private void validateRenderability(DocumentNumberRule rule) {
        var samples = new HashMap<String, String>();
        rule.allowedVariables().forEach(variable -> samples.put(variable, "sample"));
        renderer.render(rule, samples, rule.initialValue(), clock.instant());
    }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException("invalid " + name);
        }
        return value;
    }

    private static NumberingRuleDraftResult result(DocumentNumberRuleDraft draft) {
        return new NumberingRuleDraftResult(
                draft.rule().ruleCode(), draft.rule().version(), draft.lockVersion());
    }
}
