package com.tiny.platform.numbering.api;

import java.util.List;

public interface NumberingLedgerFacade {
    String exportAllocations(String ruleCode,String status,String documentNumber,String businessType,String businessId,java.time.Instant createdFrom,java.time.Instant createdTo);

    List<NumberAllocationRecord> listAllocations(
            String ruleCode, String status, String documentNumber,
            String businessType, String businessId,
            java.time.Instant createdFrom, java.time.Instant createdTo,
            int limit, long afterId);

    List<NumberAllocationHistoryRecord> listHistory(long allocationId);

    List<SequenceStateRecord> listSequenceStates(String ruleCode, int limit, long afterId);
}
