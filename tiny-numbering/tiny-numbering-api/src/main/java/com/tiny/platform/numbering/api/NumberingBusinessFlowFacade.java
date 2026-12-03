package com.tiny.platform.numbering.api;

import java.util.List;

public interface NumberingBusinessFlowFacade {
    ExternalNumberMapping registerExternalNumber(RegisterExternalNumberCommand command);
    BusinessNumberRelation link(LinkBusinessNumberCommand command);
    List<ExternalNumberMapping> externalNumbers(String aggregateType, String aggregateId);
    List<BusinessNumberRelation> relations(String aggregateType, String aggregateId);
}
