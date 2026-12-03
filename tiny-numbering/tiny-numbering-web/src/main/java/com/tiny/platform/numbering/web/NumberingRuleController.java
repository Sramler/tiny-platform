package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Set;

@RequestMapping("/sys/numbering/rules")
@RestController
@Validated
public class NumberingRuleController {

    private final NumberingRuleAdministrationFacade facade;
    private static final Set<String> SYSTEM_ATTRIBUTES = Set.of(
            "tenantCode", "organizationCode", "departmentCode", "companyCode",
            "businessUnitCode", "userCode");
    private final com.tiny.platform.numbering.core.NumberingAttributeResolver attributeResolver;
    private final com.tiny.platform.numbering.core.CurrentTenantProvider tenantProvider;

    public NumberingRuleController(NumberingRuleAdministrationFacade facade) {
        this(facade, com.tiny.platform.numbering.core.NumberingAttributeResolver.none(), () -> null);
    }

    @Autowired
    public NumberingRuleController(
            NumberingRuleAdministrationFacade facade,
            com.tiny.platform.numbering.core.NumberingAttributeResolver attributeResolver,
            com.tiny.platform.numbering.core.CurrentTenantProvider tenantProvider) {
        this.facade = facade;
        this.attributeResolver = attributeResolver;
        this.tenantProvider = tenantProvider;
    }

    @GetMapping
    public ResponseEntity<List<NumberingRuleSummary>> listRules(
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return ResponseEntity.ok(facade.listRules(offset, limit));
    }

    @GetMapping("/{ruleCode}/versions")
    public ResponseEntity<List<NumberingRuleVersionSummary>> listVersions(
            @PathVariable String ruleCode) {
        return ResponseEntity.ok(facade.listVersions(ruleCode));
    }

    @GetMapping("/audit")
    public ResponseEntity<List<RuleAdministrationAuditRecord>> listAudits(
            @RequestParam(required = false) String ruleCode,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(defaultValue = "0") @Min(0) long afterId) {
        return ResponseEntity.ok(facade.listAudits(ruleCode, action, limit, afterId));
    }

    @PostMapping("/drafts")
    public ResponseEntity<NumberingRuleDraftResult> saveDraft(
            @Valid @RequestBody SaveDraftRequest request) {
        return ResponseEntity.ok(facade.saveDraft(new SaveNumberingRuleDraftCommand(
                request.ruleCode(), request.pattern(), request.resetCycle(), request.timezone(),
                request.initialValue(), request.step(), request.maxValue(),
                request.allowedVariables())));
    }

    @PostMapping("/structured-drafts")
    public ResponseEntity<NumberingRuleDraftResult> saveStructuredDraft(
            @NotNull @RequestBody Map<String,Object> request) {
        return ResponseEntity.ok(facade.saveStructuredDraft(NumberingRuleRequests.structured(request)));
    }

    @GetMapping("/{ruleCode}/versions/{version}/structured")
    public ResponseEntity<StructuredNumberingRuleVersion> getStructuredVersion(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version) {
        return ResponseEntity.ok(facade.getStructuredVersion(ruleCode, version));
    }

    @PutMapping("/{ruleCode}/versions/{version}/structured")
    public ResponseEntity<StructuredNumberingRuleVersion> updateStructuredDraft(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version,
            @RequestParam @Min(0) long expectedVersionLock,
            @NotNull @RequestBody Map<String,Object> request) {
        return ResponseEntity.ok(facade.updateStructuredDraft(
                new UpdateStructuredNumberingRuleDraftCommand(
                        ruleCode, version, expectedVersionLock, NumberingRuleRequests.structured(request))));
    }

    @PostMapping("/{ruleCode}/versions/{version}/copy-to-draft")
    public ResponseEntity<NumberingRuleDraftResult> copyVersionToDraft(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version) {
        return ResponseEntity.ok(facade.copyVersionToDraft(
                new CopyNumberingRuleVersionCommand(ruleCode, version)));
    }

    @PostMapping("/{ruleCode}/versions/{version}/preview")
    public ResponseEntity<PreviewResponse> preview(
            @PathVariable String ruleCode,
            @PathVariable @Min(1) int version,
            @Valid @RequestBody PreviewRequest request) {
        String value = facade.preview(new PreviewNumberingRuleCommand(
                ruleCode, version, request.sampleSequence(), previewVariables(request.variables()), request.at()));
        return ResponseEntity.ok(new PreviewResponse(value));
    }

    @PostMapping("/{ruleCode}/versions/{version}/detailed-preview")
    public ResponseEntity<DetailedNumberingRulePreview> previewDetailed(
            @PathVariable String ruleCode,
            @PathVariable @Min(1) int version,
            @Valid @RequestBody PreviewRequest request) {
        return ResponseEntity.ok(facade.previewDetailed(new PreviewNumberingRuleCommand(
                ruleCode, version, request.sampleSequence(), previewVariables(request.variables()), request.at())));
    }

    private java.util.Map<String, String> previewVariables(
            java.util.Map<String, String> supplied) {
        java.util.HashMap<String, String> resolved = new java.util.HashMap<>(
                supplied == null ? java.util.Map.of() : supplied);
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getName() != null
                && authentication.getName().matches("[A-Za-z0-9_-]{1,64}")) {
            resolved.putAll(attributeResolver.resolve(
                    tenantProvider.currentTenantId(), authentication.getName(), SYSTEM_ATTRIBUTES));
        }
        return java.util.Map.copyOf(resolved);
    }

    @PostMapping("/{ruleCode}/versions/{version}/publish")
    public ResponseEntity<NumberingRuleDraftResult> publish(
            @PathVariable String ruleCode,
            @PathVariable @Min(1) int version,
            @Valid @RequestBody PublishRequest request) {
        return ResponseEntity.ok(facade.publish(new PublishNumberingRuleCommand(
                ruleCode, version, request.expectedLockVersion())));
    }

    @PostMapping("/{ruleCode}/versions/{version}/schedule-publication")
    public ResponseEntity<ScheduledPublicationResponse> schedulePublication(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version,
            @Valid @RequestBody SchedulePublicationRequest request) {
        long scheduleId = facade.schedulePublication(new ScheduleRulePublicationCommand(
                ruleCode, version, request.expectedLockVersion(), request.publishAt()));
        return ResponseEntity.ok(new ScheduledPublicationResponse(scheduleId));
    }

    @DeleteMapping("/{ruleCode}/versions/{version}")
    public ResponseEntity<Void> deleteDraft(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version,
            @Valid @RequestBody LifecycleRequest request) {
        facade.deleteDraft(new RuleLifecycleCommand(
                ruleCode, version, request.expectedLockVersion(), request.reason()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{ruleCode}/versions/{version}/retire")
    public ResponseEntity<Void> retire(
            @PathVariable String ruleCode, @PathVariable @Min(1) int version,
            @Valid @RequestBody LifecycleRequest request) {
        facade.retire(new RuleLifecycleCommand(
                ruleCode, version, request.expectedLockVersion(), request.reason()));
        return ResponseEntity.noContent().build();
    }

    public record SaveDraftRequest(
            @NotBlank @Size(max = 64) String ruleCode,
            @NotBlank @Size(max = 256) String pattern,
            @NotBlank @Size(max = 16) String resetCycle,
            @NotBlank @Size(max = 64) String timezone,
            @Min(0) long initialValue,
            @Min(1) int step,
            @Min(0) Long maxValue,
            @NotNull @Size(max = 32) Set<@NotBlank @Size(max = 64) String> allowedVariables) {
        @JsonCreator public static SaveDraftRequest json(@JsonProperty("ruleCode")Object ruleCode,@JsonProperty("pattern")Object pattern,@JsonProperty("resetCycle")Object resetCycle,@JsonProperty("timezone")Object timezone,@JsonProperty("initialValue")Object initialValue,@JsonProperty("step")Object step,@JsonProperty("maxValue")Object maxValue,@JsonProperty("allowedVariables")Object allowedVariables) {return new SaveDraftRequest(NumberingRuleRequests.text(ruleCode),NumberingRuleRequests.text(pattern),NumberingRuleRequests.text(resetCycle),NumberingRuleRequests.text(timezone),NumberingRuleRequests.number(initialValue),NumberingRuleRequests.integer(step),NumberingRuleRequests.optionalNumber(maxValue),NumberingRuleRequests.strings(allowedVariables));}
        @JsonAnySetter public void unknown(String key,Object value){NumberingRuleRequests.unknown(key,value);}

    }

    public record PreviewRequest(
            @Min(0) long sampleSequence,
            @NotNull @Size(max = 32) Map<@NotBlank String, @NotBlank String> variables,
            Instant at) {
        @JsonCreator public static PreviewRequest json(@JsonProperty("sampleSequence")Object sampleSequence,@JsonProperty("variables")Object variables,@JsonProperty("at")Object at) {return new PreviewRequest(NumberingRuleRequests.number(sampleSequence),NumberingRuleRequests.variables(variables),NumberingRuleRequests.instant(at));}
        @JsonAnySetter public void unknown(String key,Object value){NumberingRuleRequests.unknown(key,value);}

    }

    public record PublishRequest(@Min(0) long expectedLockVersion) {
        @JsonCreator public static PublishRequest json(@JsonProperty("expectedLockVersion")Object expectedLockVersion) {return new PublishRequest(NumberingRuleRequests.number(expectedLockVersion));}
        @JsonAnySetter public void unknown(String key,Object value){NumberingRuleRequests.unknown(key,value);}

    }

    public record SchedulePublicationRequest(
            @Min(0) long expectedLockVersion, @NotNull Instant publishAt) {
        @JsonCreator public static SchedulePublicationRequest json(@JsonProperty("expectedLockVersion")Object expectedLockVersion,@JsonProperty("publishAt")Object publishAt) {return new SchedulePublicationRequest(NumberingRuleRequests.number(expectedLockVersion),NumberingRuleRequests.instant(publishAt));}
        @JsonAnySetter public void unknown(String key,Object value){NumberingRuleRequests.unknown(key,value);}

    }

    public record ScheduledPublicationResponse(long scheduleId) {
    }

    public record LifecycleRequest(
            @Min(0) long expectedLockVersion,
            @NotBlank @Size(max = 500) String reason) {
        @JsonCreator public static LifecycleRequest json(@JsonProperty("expectedLockVersion")Object expectedLockVersion,@JsonProperty("reason")Object reason) {return new LifecycleRequest(NumberingRuleRequests.number(expectedLockVersion),NumberingRuleRequests.text(reason));}
        @JsonAnySetter public void unknown(String key,Object value){NumberingRuleRequests.unknown(key,value);}

    }

    public record PreviewResponse(String value) {
    }
}
