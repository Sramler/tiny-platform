package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequestMapping("/sys/numbering/business-flow")
@RestController
public class NumberingBusinessFlowController {
    private final NumberingBusinessFlowFacade facade;
    public NumberingBusinessFlowController(NumberingBusinessFlowFacade facade) { this.facade = facade; }

    @PostMapping("/external-numbers")
    public ResponseEntity<ExternalNumberMapping> register(@RequestBody RegisterExternalNumberCommand command) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.registerExternalNumber(command));
    }

    @PostMapping("/relations")
    public ResponseEntity<BusinessNumberRelation> link(@RequestBody LinkBusinessNumberCommand command) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.link(command));
    }

    @GetMapping("/{aggregateType}/{aggregateId}/external-numbers")
    public ResponseEntity<List<ExternalNumberMapping>> externalNumbers(
            @PathVariable String aggregateType, @PathVariable String aggregateId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.externalNumbers(aggregateType, aggregateId));
    }

    @GetMapping("/{aggregateType}/{aggregateId}/relations")
    public ResponseEntity<List<BusinessNumberRelation>> relations(
            @PathVariable String aggregateType, @PathVariable String aggregateId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.relations(aggregateType, aggregateId));
    }
}
