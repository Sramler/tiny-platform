package com.tiny.platform.numbering.api;

public interface NumberingSaasGovernanceFacade {
    NumberingQuotaSnapshot currentQuota();
    NumberingTemplateDiff currentTemplateDiff();
    NumberingTemplateDerivationResult deriveMissingTemplateRules(DeriveNumberingTemplatesCommand command);
}
