package com.tiny.platform.numbering.api;

import java.time.Instant;

public record RegulatoryLedgerEntry(
        long id, long allocationId, String number, String ruleCode, String ledgerBook,
        String fiscalPeriod, String businessType, String businessId, String status,
        Long reversalOfId, String postedBy, Instant postedAt) { }
