package com.tiny.platform.numbering.starter;

import com.tiny.platform.numbering.api.NumberingFacade;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import com.tiny.platform.numbering.core.DocumentNumberAllocationStore;
import com.tiny.platform.numbering.core.DocumentNumberRuleProvider;
import com.tiny.platform.numbering.core.SequenceAllocator;
import com.tiny.platform.numbering.core.ReservationExpiryService;
import com.tiny.platform.numbering.core.DocumentNumberTransactionExecutor;
import com.tiny.platform.numbering.core.DocumentNumberRuleAdministrationStore;
import com.tiny.platform.numbering.jdbc.JdbcDocumentNumberAllocationStore;
import com.tiny.platform.numbering.jdbc.JdbcDocumentNumberRuleProvider;
import com.tiny.platform.numbering.jdbc.JdbcSequenceAllocator;
import com.tiny.platform.numbering.jdbc.JdbcDocumentNumberTransactionExecutor;
import com.tiny.platform.numbering.jdbc.JdbcDocumentNumberRuleAdministrationStore;
import com.tiny.platform.numbering.jdbc.JdbcNumberingRulePolicyProvider;
import com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore;
import com.tiny.platform.numbering.jdbc.JdbcRuleAdministrationAuditStore;
import com.tiny.platform.numbering.jdbc.JdbcReservationExpiryTenantLeaseStore;
import com.tiny.platform.numbering.jdbc.JdbcNumberingQuotaGuard;
import com.tiny.platform.numbering.core.NumberingQuotaGuard;
import com.tiny.platform.numbering.core.NumberingRulePolicyProvider;
import com.tiny.platform.numbering.core.NumberingUserCodeResolver;
import com.tiny.platform.numbering.core.NumberingAttributeResolver;
import com.tiny.platform.numbering.core.ScheduledRulePublicationStore;
import com.tiny.platform.numbering.core.ScheduledRulePublicationProcessor;
import com.tiny.platform.numbering.core.ScheduledRulePublicationExecutor;
import com.tiny.platform.numbering.core.RuleAdministrationAuditStore;
import com.tiny.platform.numbering.core.ReservationExpiryTenantLeaseStore;
import com.tiny.platform.numbering.core.ClusterReservationExpiryProcessor;
import com.tiny.platform.numbering.core.NumberingOutboxPublisher;
import com.tiny.platform.numbering.core.NumberingOutboxProcessor;
import com.tiny.platform.numbering.core.NumberingOutboxStore;
import com.tiny.platform.numbering.jdbc.JdbcNumberingOutboxStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.UUID;
import io.micrometer.core.instrument.MeterRegistry;

@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration"
})
@ConditionalOnBean({JdbcClient.class, PlatformTransactionManager.class})
public class NumberingAutoConfiguration {

    @Bean @ConditionalOnBean(MeterRegistry.class) @ConditionalOnMissingBean
    NumberingOperationalMetrics numberingOperationalMetrics(JdbcClient jdbc,MeterRegistry registry){
        return new NumberingOperationalMetrics(jdbc,registry);
    }
    @Bean @ConditionalOnBean(NumberingOperationalMetrics.class)
    NumberingMetricsWorker numberingMetricsWorker(NumberingOperationalMetrics metrics){return new NumberingMetricsWorker(metrics);}

    @Bean
    @ConditionalOnMissingBean
    NumberingOutboxStore numberingOutboxStore(
            JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcNumberingOutboxStore(jdbc, transactionManager);
    }

    @Bean
    @ConditionalOnBean(NumberingOutboxPublisher.class)
    @ConditionalOnMissingBean
    NumberingOutboxProcessor numberingOutboxProcessor(NumberingOutboxStore store,
            NumberingOutboxPublisher publisher, Clock clock) {
        return new NumberingOutboxProcessor(store, publisher, clock,
                "numbering-" + UUID.randomUUID(), 100, 10);
    }

    @Bean
    @ConditionalOnBean(NumberingOutboxProcessor.class)
    @ConditionalOnProperty(prefix = "tiny.numbering.outbox", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    NumberingOutboxWorker numberingOutboxWorker(NumberingOutboxProcessor processor) {
        return new NumberingOutboxWorker(processor);
    }

    @Bean
    @ConditionalOnMissingBean
    NumberingQuotaGuard numberingQuotaGuard(JdbcClient jdbc) {
        return new JdbcNumberingQuotaGuard(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    ScheduledRulePublicationStore scheduledRulePublicationStore(
            JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcScheduledRulePublicationStore(jdbc, transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    RuleAdministrationAuditStore ruleAdministrationAuditStore(JdbcClient jdbc) {
        return new JdbcRuleAdministrationAuditStore(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    ReservationExpiryTenantLeaseStore reservationExpiryTenantLeaseStore(
            JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcReservationExpiryTenantLeaseStore(jdbc, transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    ClusterReservationExpiryProcessor clusterReservationExpiryProcessor(
            ReservationExpiryTenantLeaseStore leases, ReservationExpiryService expiry,
            Clock clock) {
        return new ClusterReservationExpiryProcessor(leases, expiry, clock, 200);
    }

    @Bean
    @ConditionalOnProperty(prefix = "tiny.numbering.expiry", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    ReservationExpiryClusterWorker reservationExpiryClusterWorker(
            ClusterReservationExpiryProcessor processor) {
        return new ReservationExpiryClusterWorker(processor);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledRulePublicationExecutor.class)
    ScheduledRulePublicationExecutor missingScheduledPublicationAuthorization() {
        return task->{throw new IllegalStateException("Authorized publication executor required");};
    }

    @Bean
    @ConditionalOnMissingBean
    ScheduledRulePublicationProcessor scheduledRulePublicationProcessor(
            ScheduledRulePublicationStore schedules,
            ScheduledRulePublicationExecutor executor, Clock clock) {
        return new ScheduledRulePublicationProcessor(schedules, executor, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    DocumentNumberRuleProvider documentNumberRuleProvider(JdbcClient jdbc) {
        return new JdbcDocumentNumberRuleProvider(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    NumberingRulePolicyProvider numberingRulePolicyProvider(JdbcClient jdbc) {
        return new JdbcNumberingRulePolicyProvider(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    SequenceAllocator documentSequenceAllocator(
            JdbcClient jdbc,
            PlatformTransactionManager transactionManager) {
        return new JdbcSequenceAllocator(jdbc, transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    DocumentNumberAllocationStore documentNumberAllocationStore(JdbcClient jdbc) {
        return new JdbcDocumentNumberAllocationStore(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    Clock documentNumberClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    NumberingAttributeResolver numberingAttributeResolver(
            ObjectProvider<NumberingUserCodeResolver> userCodeResolver) {
        NumberingUserCodeResolver legacy = userCodeResolver.getIfAvailable(NumberingUserCodeResolver::identity);
        return (tenantId, actorId, requested) -> requested.contains("userCode")
                ? java.util.Map.of("userCode", legacy.resolve(actorId)) : java.util.Map.of();
    }

    @Bean
    @ConditionalOnMissingBean
    ReservationExpiryService documentReservationExpiryService(
            DocumentNumberAllocationStore allocationStore, Clock clock) {
        return new ReservationExpiryService(allocationStore, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    DocumentNumberTransactionExecutor documentNumberTransactionExecutor(
            PlatformTransactionManager transactionManager) {
        return new JdbcDocumentNumberTransactionExecutor(transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    DocumentNumberRuleAdministrationStore documentNumberRuleAdministrationStore(
            JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcDocumentNumberRuleAdministrationStore(jdbc, transactionManager);
    }


}
