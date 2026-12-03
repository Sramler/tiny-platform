package com.tiny.platform.tenantmanagement.infrastructure.spring.service;

import com.tiny.platform.tenantmanagement.application.port.TenantStorageUsageContributor;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;

class TenantRetainedStorageUsageTest {
    @AfterEach void clear(){TransactionSynchronizationManager.setActualTransactionActive(false);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);}
    @Test void missingNativeExportContributionCannotBeTreatedAsEmptyStorage(){
        assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(contribution("other-storage",1)))).isInstanceOf(IllegalStateException.class);
    }
    @Test void duplicateOwnerContributionCannotDoubleCount(){assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(contribution("export-artifact",1),contribution("export-artifact",2)))).isInstanceOf(IllegalArgumentException.class);}
    @Test void noTransactionAndDefaultIsolationAreRejected(){
        var usage=new TenantRetainedStorageUsage(List.of(contribution("export-artifact",1),contribution("scoped-avatar",0)));
        assertThatThrownBy(()->usage.retainedBytes(42)).isInstanceOf(IllegalStateException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(()->usage.retainedBytes(42)).isInstanceOf(IllegalStateException.class);
    }
    @Test void storageFailuresAndInvalidMeasurementsCannotFreeQuota(){
        held();assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(contribution("export-artifact",-1),contribution("scoped-avatar",0))).retainedBytes(42)).isInstanceOf(IllegalStateException.class);
        TenantStorageUsageContributor failed=new TenantStorageUsageContributor(){public String contributionId(){return "export-artifact";}public long retainedBytes(long tenant){throw new org.springframework.dao.DataAccessResourceFailureException("owned test unavailable");}};
        assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(failed,contribution("scoped-avatar",0))).retainedBytes(42)).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }
    @Test void overflowCannotTurnRetainedStorageNegative(){held();assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(contribution("export-artifact",Long.MAX_VALUE),contribution("scoped-avatar",1))).retainedBytes(42)).isInstanceOf(ArithmeticException.class);}
    @Test void exactTenantAndAllRequiredContributionsAreCounted(){held();assertThat(new TenantRetainedStorageUsage(List.of(contribution("export-artifact",80),contribution("scoped-avatar",20))).retainedBytes(42)).isEqualTo(100);assertThatThrownBy(()->new TenantRetainedStorageUsage(List.of(contribution("export-artifact",80),contribution("scoped-avatar",0))).retainedBytes(0)).isInstanceOf(IllegalArgumentException.class);}
    private void held(){TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);}
    private TenantStorageUsageContributor contribution(String id,long bytes){return new TenantStorageUsageContributor(){public String contributionId(){return id;}public long retainedBytes(long tenant){assertThat(tenant).isEqualTo(42);return bytes;}};}
}
