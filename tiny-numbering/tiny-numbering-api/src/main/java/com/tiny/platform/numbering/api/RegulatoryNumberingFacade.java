package com.tiny.platform.numbering.api;

import java.util.List;

public interface RegulatoryNumberingFacade {
    RegulatoryLedgerEntry post(PostRegulatoryNumberCommand command);
    RegulatoryGovernanceRequest requestAction(RequestRegulatoryActionCommand command);
    RegulatoryGovernanceRequest approveAction(ApproveRegulatoryActionCommand command);
    RegulatoryGovernanceRequest rejectAction(RejectRegulatoryActionCommand command);
    List<RegulatoryLedgerEntry> entries(String ledgerBook, String fiscalPeriod, int limit);
}
