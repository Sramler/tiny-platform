package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.NumberingRuleAdministrationFacade;
import com.tiny.platform.numbering.api.NumberingFacade;
import com.tiny.platform.numbering.api.NumberingLedgerFacade;
import com.tiny.platform.numbering.api.NumberingSaasGovernanceFacade;
import com.tiny.platform.numbering.api.NumberingBusinessFlowFacade;
import com.tiny.platform.numbering.api.RegulatoryNumberingFacade;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@AutoConfiguration(afterName = "com.tiny.platform.numbering.starter.NumberingAutoConfiguration")
@ConditionalOnBean(NumberingRuleAdministrationFacade.class)
public class NumberingWebAutoConfiguration {

    @Bean @ConditionalOnMissingBean @ConditionalOnBean(RegulatoryNumberingFacade.class)
    RegulatoryNumberingController regulatoryNumberingController(RegulatoryNumberingFacade facade){
        return new RegulatoryNumberingController(facade);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(NumberingBusinessFlowFacade.class)
    NumberingBusinessFlowController numberingBusinessFlowController(NumberingBusinessFlowFacade facade) {
        return new NumberingBusinessFlowController(facade);
    }

    @Bean
    WebMvcConfigurer numberingInvocationWebMvcConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
                registry.addInterceptor(new NumberingInvocationInterceptor())
                        .addPathPatterns("/sys/numbering/**");
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    NumberingRuleController numberingRuleController(
            NumberingRuleAdministrationFacade facade,
            com.tiny.platform.numbering.core.NumberingAttributeResolver resolver,
            com.tiny.platform.numbering.core.CurrentTenantProvider tenantProvider) {
        return new NumberingRuleController(facade, resolver, tenantProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(NumberingSaasGovernanceFacade.class)
    NumberingGovernanceController numberingGovernanceController(NumberingSaasGovernanceFacade facade) {
        return new NumberingGovernanceController(facade);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(NumberingFacade.class)
    NumberingOperationController numberingOperationController(
            NumberingFacade facade, NumberingLedgerFacade ledger) {
        return new NumberingOperationController(facade, ledger);
    }
}
