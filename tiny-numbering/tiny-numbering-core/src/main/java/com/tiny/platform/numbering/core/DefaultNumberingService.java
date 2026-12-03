package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.numbering.api.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.Set;

public final class DefaultNumberingService implements NumberingFacade {

    private final CurrentTenantProvider tenantProvider;
    private final DocumentNumberRuleProvider ruleProvider;
    private final SequenceAllocator sequenceAllocator;
    private final DocumentNumberAllocationStore allocationStore;
    private final PeriodKeyResolver periodKeyResolver;
    private final DocumentNumberRenderer renderer;
    private final Clock clock;
    private final DocumentNumberTransactionExecutor transactionExecutor;
    private final NumberingRulePolicyProvider policyProvider;
    private final NumberingQuotaGuard quotaGuard;
    private static final Set<String> SYSTEM_ATTRIBUTES = Set.of(
            "tenantCode", "organizationCode", "departmentCode", "companyCode",
            "businessUnitCode", "userCode");
    private final NumberingAttributeResolver attributeResolver;

    public DefaultNumberingService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleProvider ruleProvider,
            SequenceAllocator sequenceAllocator,
            DocumentNumberAllocationStore allocationStore,
            Clock clock,
            DocumentNumberTransactionExecutor transactionExecutor) {
        this(tenantProvider, ruleProvider, sequenceAllocator, allocationStore, clock,
                transactionExecutor, (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.REJECT,
                        GapPolicy.ALLOW_WITH_AUDIT, true), NumberingQuotaGuard.unlimited(),
                legacyAttributes(NumberingUserCodeResolver.identity()));
    }

    public DefaultNumberingService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleProvider ruleProvider,
            SequenceAllocator sequenceAllocator,
            DocumentNumberAllocationStore allocationStore,
            Clock clock,
            DocumentNumberTransactionExecutor transactionExecutor,
            NumberingRulePolicyProvider policyProvider) {
        this(tenantProvider, ruleProvider, sequenceAllocator, allocationStore, clock,
                transactionExecutor, policyProvider, NumberingQuotaGuard.unlimited(),
                legacyAttributes(NumberingUserCodeResolver.identity()));
    }

    public DefaultNumberingService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleProvider ruleProvider,
            SequenceAllocator sequenceAllocator,
            DocumentNumberAllocationStore allocationStore,
            Clock clock,
            DocumentNumberTransactionExecutor transactionExecutor,
            NumberingRulePolicyProvider policyProvider,
            NumberingQuotaGuard quotaGuard) {
        this(tenantProvider, ruleProvider, sequenceAllocator, allocationStore, clock,
                transactionExecutor, policyProvider, quotaGuard, legacyAttributes(NumberingUserCodeResolver.identity()));
    }

    public DefaultNumberingService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleProvider ruleProvider,
            SequenceAllocator sequenceAllocator,
            DocumentNumberAllocationStore allocationStore,
            Clock clock,
            DocumentNumberTransactionExecutor transactionExecutor,
            NumberingRulePolicyProvider policyProvider,
            NumberingQuotaGuard quotaGuard,
            NumberingUserCodeResolver userCodeResolver) {
        this(tenantProvider, ruleProvider, sequenceAllocator, allocationStore, clock,
                transactionExecutor, policyProvider, quotaGuard, legacyAttributes(userCodeResolver));
    }

    public DefaultNumberingService(
            CurrentTenantProvider tenantProvider,
            DocumentNumberRuleProvider ruleProvider,
            SequenceAllocator sequenceAllocator,
            DocumentNumberAllocationStore allocationStore,
            Clock clock,
            DocumentNumberTransactionExecutor transactionExecutor,
            NumberingRulePolicyProvider policyProvider,
            NumberingQuotaGuard quotaGuard,
            NumberingAttributeResolver attributeResolver) {
        this.tenantProvider = tenantProvider;
        this.ruleProvider = ruleProvider;
        this.sequenceAllocator = sequenceAllocator;
        this.allocationStore = allocationStore;
        this.periodKeyResolver = new PeriodKeyResolver();
        this.renderer = new DocumentNumberRenderer();
        this.clock = clock;
        this.transactionExecutor = transactionExecutor;
        this.policyProvider = policyProvider;
        this.quotaGuard = quotaGuard;
        this.attributeResolver = Objects.requireNonNull(attributeResolver, "attributeResolver");
    }

    @Override
    public GeneratedNumber generateAndBind(GenerateNumberCommand command) {
        validate(command);
        return transactionExecutor.required(() -> generate(
                command.ruleCode(), command.requestId(), command.businessType(),
                command.businessId(), command.variables(), command.invocation(),
                AllocationStatus.BOUND, null,
                fingerprint(command.ruleCode(), command.businessType(), command.businessId(), command.variables())));
    }

    @Override
    public GeneratedNumber registerManualAndBind(RegisterManualNumberCommand command) {
        return transactionExecutor.required(() -> registerManual(command));
    }

    private GeneratedNumber registerManual(RegisterManualNumberCommand command) {
        Objects.requireNonNull(command, "command");
        requireText(command.ruleCode(), "ruleCode");
        requireText(command.requestId(), "requestId");
        requireText(command.businessType(), "businessType");
        requireText(command.businessId(), "businessId");
        requireText(command.reason(), "reason");
        if (command.number() == null || !command.number().matches("[A-Za-z0-9._/-]{1,128}")) {
            throw new IllegalArgumentException("invalid manual number");
        }
        String tenantId = tenantProvider.requiredTenantId();
        DocumentNumberRule rule = ruleProvider.getRequired(tenantId, command.ruleCode());
        RuntimeNumberingPolicy policy = policyProvider.getRequired(tenantId, command.ruleCode());
        if (policy.encodingMode() == EncodingMode.AUTO) {
            throw new IllegalStateException("rule does not allow manual numbering");
        }
        if (policy.identifier() && policy.duplicatePolicy() == DuplicatePolicy.ALLOW_WITHIN_SCOPE) {
            throw new IllegalStateException("formal identifiers cannot allow duplicates");
        }
        String requestFingerprint = fingerprint(
                command.ruleCode(), "manual\n" + command.businessType(),
                command.businessId() + "\n" + command.number(), java.util.Map.of());
        var replay = allocationStore.findByRequest(
                tenantId, command.ruleCode(), command.requestId(), requestFingerprint);
        if (replay.isPresent()) {
            return replay.get();
        }
        quotaGuard.consumeAllocation(tenantId, clock.instant());
        try {
            return allocationStore.saveManual(
                    tenantId, command.ruleCode(), command.requestId(), requestFingerprint,
                    command.businessType(), command.businessId(), command.number(), rule.version(),
                    command.reason(), command.invocation(), policy.duplicatePolicy(), clock.instant());
        } catch (DuplicateNumberException exception) {
            if (policy.duplicatePolicy() == DuplicatePolicy.RETURN_EXISTING) {
                return allocationStore.findByNumberForBusiness(
                                tenantId, command.number(), command.businessType(), command.businessId())
                        .orElseThrow(() -> exception);
            }
            throw exception;
        }
    }

    @Override
    public GeneratedNumber reserve(ReserveNumberCommand command) {
        Objects.requireNonNull(command, "command");
        requireText(command.ruleCode(), "ruleCode");
        requireText(command.requestId(), "requestId");
        requireText(command.businessType(), "businessType");
        if (command.expiresAt() == null || !command.expiresAt().isAfter(clock.instant())) {
            throw new IllegalArgumentException("expiresAt must be in the future");
        }
        return transactionExecutor.required(() -> generate(
                command.ruleCode(), command.requestId(), command.businessType(), null,
                command.variables(), command.invocation(), AllocationStatus.RESERVED, command.expiresAt(),
                fingerprint(command.ruleCode(), command.businessType(), "", command.variables())));
    }

    @Override
    public GeneratedNumber bind(BindNumberCommand command) {
        Objects.requireNonNull(command, "command");
        requirePositive(command.allocationId(), "allocationId");
        requireText(command.businessType(), "businessType");
        requireText(command.businessId(), "businessId");
        requireText(command.requestId(), "requestId");
        return allocationStore.bind(
                tenantProvider.requiredTenantId(), command.allocationId(), command.businessType(),
                command.businessId(), command.requestId(),
                fingerprint("bind", command.businessType(), command.businessId(), java.util.Map.of()),
                clock.instant());
    }

    @Override
    public void release(ReleaseNumberCommand command) {
        Objects.requireNonNull(command, "command");
        transition(command.allocationId(), AllocationStatus.RESERVED, AllocationStatus.RELEASED,
                command.reason(), command.requestId());
    }

    @Override
    public void voidNumber(VoidNumberCommand command) {
        Objects.requireNonNull(command, "command");
        transition(command.allocationId(), AllocationStatus.BOUND, AllocationStatus.VOIDED,
                command.reason(), command.requestId());
    }

    @Override
    public GeneratedNumber replace(ReplaceNumberCommand command) {
        Objects.requireNonNull(command, "command");
        requirePositive(command.originalAllocationId(), "originalAllocationId");
        requireText(command.ruleCode(), "ruleCode");
        requireText(command.requestId(), "requestId");
        requireText(command.reason(), "reason");
        String tenantId = tenantProvider.requiredTenantId();
        String replacementFingerprint = fingerprint(
                command.ruleCode(), "replace\n" + command.reason(),
                Long.toString(command.originalAllocationId()),
                command.variables());
        return transactionExecutor.required(() -> {
            var replay = allocationStore.findReplacementByRequest(
                    tenantId, command.originalAllocationId(), command.requestId(),
                    replacementFingerprint);
            if (replay.isPresent()) {
                return replay.get();
            }
            ReplacementSource source = allocationStore.voidForReplacement(
                    tenantId, command.originalAllocationId(), command.reason(), command.requestId(),
                    replacementFingerprint, clock.instant());
            String allocationRequestId = internalReplacementRequestId(
                    tenantId, command.originalAllocationId(), command.requestId());
            GeneratedNumber replacement = generate(
                    command.ruleCode(), allocationRequestId, source.businessType(), source.businessId(),
                    command.variables(), NumberingInvocationContext.current(),
                    AllocationStatus.BOUND, null, replacementFingerprint);
            allocationStore.linkReplacement(
                    tenantId, command.originalAllocationId(), replacement.allocationId(),
                    command.reason(), command.requestId(), replacementFingerprint, clock.instant());
            return replacement;
        });
    }

    private GeneratedNumber generate(
            String ruleCode,
            String requestId,
            String businessType,
            String businessId,
            java.util.Map<String, String> variables,
            Invocation invocation,
            AllocationStatus status,
            Instant expiresAt,
            String fingerprint) {
        String tenantId = tenantProvider.requiredTenantId();
        DocumentNumberRule rule = ruleProvider.getRequired(tenantId, ruleCode);
        if (!rule.enabled()) {
            throw new IllegalStateException("document number rule is disabled");
        }
        variables = resolveSystemAttributes(rule, variables, invocation);
        fingerprint = fingerprint(ruleCode, businessType, businessId, variables);
        var replay = allocationStore.findByRequest(
                tenantId, ruleCode, requestId, fingerprint);
        if (replay.isPresent()) {
            return replay.get();
        }

        quotaGuard.consumeAllocation(tenantId, clock.instant());

        Instant now = clock.instant();
        String periodKey = periodKeyResolver.resolve(rule, now);
        String partitionKey = variables.getOrDefault("partition", "");
        RuntimeNumberingPolicy policy = policyProvider.getRequired(tenantId, ruleCode);
        if (status == AllocationStatus.BOUND && policy.gapPolicy() == GapPolicy.REUSE_RELEASED) {
            var recycled = allocationStore.claimReleased(
                    tenantId, ruleCode, periodKey, partitionKey, requestId, fingerprint,
                    businessType, businessId, invocation, now);
            if (recycled.isPresent()) return recycled.get();
        }
        SequenceScope scope = new SequenceScope(
                tenantId, "document", rule.ruleCode(), periodKey, partitionKey);
        int maxAttempts = policy.duplicatePolicy() == DuplicatePolicy.RETRY_GENERATION ? 10 : 1;
        DuplicateNumberException lastConflict = null;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String allocationRequestId = attempt == 0 ? requestId : requestId + "#duplicate:" + attempt;
            SequenceAllocation allocation = sequenceAllocator.next(
                    scope, allocationRequestId, rule.initialValue(), rule.step(), rule.maxValue());
            String value = renderer.render(rule, variables, allocation.value(), now);
            GeneratedNumber generated = new GeneratedNumber(
                    0, value, allocation.value(), periodKey, partitionKey, rule.version());
            try {
                return allocationStore.save(
                        tenantId, ruleCode, requestId, fingerprint, businessType, businessId,
                        generated, invocation, policy.duplicatePolicy(), status, expiresAt, now);
            } catch (DuplicateNumberException conflict) {
                lastConflict = conflict;
                if (policy.duplicatePolicy() == DuplicatePolicy.RETURN_EXISTING) {
                    return allocationStore.findByNumberForBusiness(
                                    tenantId, value, businessType, businessId)
                            .orElseThrow(() -> conflict);
                }
                if (policy.duplicatePolicy() != DuplicatePolicy.RETRY_GENERATION) throw conflict;
            }
        }
        throw new IllegalStateException("duplicate retry limit exhausted", lastConflict);
    }

    private Map<String, String> resolveSystemAttributes(
            DocumentNumberRule rule, Map<String, String> supplied,
            Invocation invocation) {
        HashMap<String, String> resolved = new HashMap<>(supplied == null ? Map.of() : supplied);
        Set<String> requested = new java.util.HashSet<>(rule.allowedVariables());
        requested.retainAll(SYSTEM_ATTRIBUTES);
        if (!requested.isEmpty()) {
            String actorId = invocation == null ? null : invocation.actorId();
            Map<String, String> trusted = attributeResolver.resolve(rule.tenantId(), actorId, Set.copyOf(requested));
            for (String attribute : requested) {
                String value = trusted.get(attribute);
                if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
                    throw new IllegalStateException("stable numbering attribute is unavailable: " + attribute);
                }
                resolved.put(attribute, value);
            }
        }
        return Map.copyOf(resolved);
    }

    private static NumberingAttributeResolver legacyAttributes(NumberingUserCodeResolver resolver) {
        return (tenantId, actorId, requested) -> requested.contains("userCode")
                ? Map.of("userCode", resolver.resolve(actorId)) : Map.of();
    }

    private static void validate(GenerateNumberCommand command) {
        Objects.requireNonNull(command, "command");
        requireText(command.ruleCode(), "ruleCode");
        requireText(command.requestId(), "requestId");
        requireText(command.businessType(), "businessType");
        requireText(command.businessId(), "businessId");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException("invalid " + name);
        }
    }

    private void transition(
            long allocationId,
            AllocationStatus expected,
            AllocationStatus target,
            String reason,
            String requestId) {
        requirePositive(allocationId, "allocationId");
        requireText(reason, "reason");
        requireText(requestId, "requestId");
        allocationStore.transition(
                tenantProvider.requiredTenantId(), allocationId, expected, target,
                reason, requestId,
                fingerprint(target.name(), reason, Long.toString(allocationId), java.util.Map.of()),
                clock.instant());
    }

    private static void requirePositive(long value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException("invalid " + name);
        }
    }

    private static String fingerprint(
            String ruleCode,
            String businessType,
            String businessId,
            java.util.Map<String, String> variables) {
        String canonical = ruleCode + "\n" + businessType + "\n"
                + businessId + "\n" + new TreeMap<>(variables);
        try {
            return sha256(canonical);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String sha256(String value) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String internalReplacementRequestId(
            String tenantId, long originalAllocationId, String requestId) {
        try {
            return sha256("replacement\n" + tenantId + "\n" + originalAllocationId + "\n" + requestId);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
