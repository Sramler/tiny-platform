package com.tiny.platform.boot.pbac;
import com.tiny.platform.infrastructure.auth.user.pbac.NativeAvatarStorageUsageContributor;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage;
import com.tiny.platform.infrastructure.export.pbac.NativeExportStorageUsageContributor;
import java.util.*;import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.core.io.DefaultResourceLoader;
import static org.junit.jupiter.api.Assertions.*;
/** Current numeric locking reads across both physical owners, even with a preexisting stale RR view. */
class NativeAvatarRetainedQuotaMySqlIT extends NativeAvatarCommandsMySqlIT {
 TenantRetainedStorageUsage usage;
 @BeforeEach void retainedFixture()throws Exception{var migration=new SpringLiquibase();migration.setDataSource(source);migration.setResourceLoader(new DefaultResourceLoader());migration.setChangeLog("classpath:db/changelog/407-pbac-native-export.yaml");migration.afterPropertiesSet();usage=new TenantRetainedStorageUsage(List.of(new NativeAvatarStorageUsageContributor(source),new NativeExportStorageUsageContributor(source,8)));}
 TransactionTemplate tx(){var result=new TransactionTemplate(new DataSourceTransactionManager(source));result.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);result.setTimeout(10);return result;}
 @Test void retainedAvatarStillConsumesQuotaAfterMembershipExitUntilActualDeletion()throws Exception{
  var image=avatars.uploadOwn(uploadCommand("0"));jdbc.update("UPDATE tenant_user SET status='EXITED',left_at=NOW(6) WHERE tenant_id=11 AND user_id=7");assertEquals(image.size(),tx().<Long>execute(s->usage.retainedBytes(11)).longValue());
  jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(12,'pbac_avatar_other','Owned other',TRUE,'ACTIVE',5)");assertEquals(0L,tx().<Long>execute(s->usage.retainedBytes(12)).longValue());
  jdbc.update("DELETE FROM user_scope_avatar WHERE tenant_id=11 AND user_id=7");assertEquals(0L,tx().<Long>execute(s->usage.retainedBytes(11)).longValue());
 }
 @Test void oldRepeatableReadSnapshotDoesNotHideLaterNativeAvatarCommittedBytes()throws Exception{
  var proof=VerifiedCredentialContext.current();var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
  try{tx().execute(s->{assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar WHERE tenant_id=11",Integer.class));var committed=pool.submit(()->{
    try(var original=VerifiedCredentialContext.bind(proof)){org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("TENANT");com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(11L);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(11L);return avatars.uploadOwn(uploadCommand("0")).size();}finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.core.oauth.tenant.TenantContext.clear();VerifiedCredentialContext.clear();}});
    try{long bytes=committed.get(5,java.util.concurrent.TimeUnit.SECONDS);assertTrue(bytes>0);assertEquals(bytes,usage.retainedBytes(11));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar WHERE tenant_id=11",Integer.class));return null;}catch(Exception failure){throw new RuntimeException(failure);}});
  }finally{pool.shutdownNow();}
 }
}
