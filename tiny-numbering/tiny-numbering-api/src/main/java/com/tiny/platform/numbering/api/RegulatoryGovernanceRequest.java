package com.tiny.platform.numbering.api;

import java.time.Instant;

public record RegulatoryGovernanceRequest(
        long id, long ledgerEntryId, RegulatoryActionType actionType, String status,
        String reason, String requestedBy, String approvedBy, Instant requestedAt,
        Instant decidedAt, Long resultLedgerEntryId) { }
