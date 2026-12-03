package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RequestMapping("/sys/numbering/numbers")
@RestController
public class NumberingOperationController {
    private final NumberingFacade facade;
    private final NumberingLedgerFacade ledger;

    public NumberingOperationController(NumberingFacade facade, NumberingLedgerFacade ledger) {
        this.facade = facade;
        this.ledger = ledger;
    }

    @GetMapping
    public Object list(@RequestParam(required = false) String ruleCode,
                       @RequestParam(required = false) String status,
                       @RequestParam(required = false) String documentNumber,
                       @RequestParam(required = false) String businessType,
                       @RequestParam(required = false) String businessId,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.Instant createdFrom,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.Instant createdTo,
                       @RequestParam(defaultValue = "50") int limit,
                       @RequestParam(defaultValue = "0") long afterId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(ledger.listAllocations(ruleCode, status, documentNumber, businessType, businessId,
                createdFrom, createdTo, limit, afterId));
    }

    @GetMapping("/{allocationId}/history")
    public Object history(@PathVariable long allocationId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(ledger.listHistory(allocationId));
    }

    @GetMapping("/sequence-states")
    public Object sequenceStates(@RequestParam(required = false) String ruleCode,
                                 @RequestParam(defaultValue = "50") int limit,
                                 @RequestParam(defaultValue = "0") long afterId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(ledger.listSequenceStates(ruleCode, limit, afterId));
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<String> export(
            @RequestParam(required = false) String ruleCode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String documentNumber,
            @RequestParam(required = false) String businessType,
            @RequestParam(required = false) String businessId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.Instant createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.Instant createdTo) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .header("Content-Disposition","attachment; filename=numbering-log.csv")
            .body(ledger.exportAllocations(ruleCode,status,documentNumber,businessType,businessId,createdFrom,createdTo));
    }

    @PostMapping("/manual")
    public ResponseEntity<GeneratedNumber> registerManual(
            @Valid @RequestBody ManualNumberRequest request) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.registerManualAndBind(new RegisterManualNumberCommand(
                request.ruleCode(), request.requestId(), request.businessType(),
                request.businessId(), request.number(), request.reason())));
    }

    @PostMapping("/{allocationId}/release")
    public ResponseEntity<Void> release(@PathVariable long allocationId,
                                        @Valid @RequestBody InterventionRequest request) {
        facade.release(new ReleaseNumberCommand(allocationId, request.reason(), request.requestId()));
        return ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build();
    }

    @PostMapping("/{allocationId}/void")
    public ResponseEntity<Void> voidNumber(@PathVariable long allocationId,
                                           @Valid @RequestBody InterventionRequest request) {
        facade.voidNumber(new VoidNumberCommand(allocationId, request.reason(), request.requestId()));
        return ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build();
    }

    @PostMapping("/{allocationId}/replace")
    public ResponseEntity<GeneratedNumber> replace(
            @PathVariable long allocationId, @Valid @RequestBody ReplaceNumberRequest request) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.replace(new ReplaceNumberCommand(
                allocationId, request.ruleCode(), request.requestId(),
                request.reason(), request.variables())));
    }

    public record ManualNumberRequest(
            @NotBlank @Size(max = 64) String ruleCode,
            @NotBlank @Size(max = 128) String requestId,
            @NotBlank @Size(max = 64) String businessType,
            @NotBlank @Size(max = 128) String businessId,
            @NotBlank @Size(max = 128) String number,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record InterventionRequest(
            @NotBlank @Size(max = 128) String requestId,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ReplaceNumberRequest(
            @NotBlank @Size(max = 64) String ruleCode,
            @NotBlank @Size(max = 128) String requestId,
            @NotBlank @Size(max = 500) String reason,
            java.util.Map<String, String> variables) {
        public ReplaceNumberRequest {
            variables = variables == null ? java.util.Map.of() : java.util.Map.copyOf(variables);
        }
    }
}
