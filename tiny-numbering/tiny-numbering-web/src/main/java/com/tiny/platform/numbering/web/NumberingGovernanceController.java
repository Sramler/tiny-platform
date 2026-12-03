package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.NumberingQuotaSnapshot;
import com.tiny.platform.numbering.api.NumberingSaasGovernanceFacade;
import com.tiny.platform.numbering.api.NumberingTemplateDerivationResult;
import com.tiny.platform.numbering.api.NumberingTemplateDiff;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequestMapping("/sys/numbering/governance")
@RestController
public class NumberingGovernanceController {
    private final NumberingSaasGovernanceFacade facade;

    public NumberingGovernanceController(NumberingSaasGovernanceFacade facade) {
        this.facade = facade;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(NumberingTemplateDerivationRequest.InvalidSelection.class)
    public ResponseEntity<java.util.Map<String,String>> invalidSelection(){return ResponseEntity.badRequest().body(java.util.Map.of("error","invalid_template_selection"));}

    @GetMapping("/quota")
    public ResponseEntity<NumberingQuotaSnapshot> quota() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.currentQuota());
    }

    @GetMapping("/template-diff")
    public ResponseEntity<NumberingTemplateDiff> templateDiff() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.currentTemplateDiff());
    }

    @PostMapping("/derive-missing")
    public ResponseEntity<NumberingTemplateDerivationResult> deriveMissing(@org.springframework.web.bind.annotation.RequestBody java.util.Map<String,Object> request) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.deriveMissingTemplateRules(NumberingTemplateDerivationRequest.command(request)));
    }
}
