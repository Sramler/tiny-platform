package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RequestMapping("/sys/numbering/regulatory")
@RestController
public class RegulatoryNumberingController {
    private final RegulatoryNumberingFacade facade;
    public RegulatoryNumberingController(RegulatoryNumberingFacade facade){this.facade=facade;}

    @PostMapping("/postings")
    public ResponseEntity<RegulatoryLedgerEntry> post(@RequestBody PostRequest r){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.post(new PostRegulatoryNumberCommand(r.ruleCode,r.requestId,r.ledgerBook,
                r.fiscalPeriod,r.businessType,r.businessId,r.variables,null)));
    }
    @PostMapping("/actions")
    public ResponseEntity<RegulatoryGovernanceRequest> request(@RequestBody ActionRequest r){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.requestAction(new RequestRegulatoryActionCommand(
                r.ledgerEntryId,r.actionType,r.reason,r.requestId,null)));
    }
    @PostMapping("/actions/{id}/approve")
    public ResponseEntity<RegulatoryGovernanceRequest> approve(@PathVariable long id,@RequestBody ApproveRequest r){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.approveAction(new ApproveRegulatoryActionCommand(id,r.requestId,
                r.reversalBusinessType,r.reversalBusinessId,r.variables,null)));
    }
    @PostMapping("/actions/{id}/reject")
    public ResponseEntity<RegulatoryGovernanceRequest> reject(@PathVariable long id,@RequestBody RejectRequest r){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.rejectAction(new RejectRegulatoryActionCommand(id,r.reason,r.requestId,null)));
    }
    @GetMapping("/entries")
    public ResponseEntity<List<RegulatoryLedgerEntry>> entries(@RequestParam String ledgerBook,
            @RequestParam String fiscalPeriod,@RequestParam(defaultValue="200") int limit){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(facade.entries(ledgerBook,fiscalPeriod,limit));
    }
    public record PostRequest(String ruleCode,String requestId,String ledgerBook,String fiscalPeriod,
            String businessType,String businessId,Map<String,String> variables){}
    public record ActionRequest(long ledgerEntryId,RegulatoryActionType actionType,String reason,String requestId){}
    public record ApproveRequest(String requestId,String reversalBusinessType,String reversalBusinessId,Map<String,String> variables){}
    public record RejectRequest(String reason,String requestId){}
}
