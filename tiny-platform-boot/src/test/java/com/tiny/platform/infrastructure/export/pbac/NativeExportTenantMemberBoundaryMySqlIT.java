package com.tiny.platform.infrastructure.export.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import static org.junit.jupiter.api.Assertions.*;

/** The export row kernel must retain the member-list boundary even under a broad allowing policy. */
class NativeExportTenantMemberBoundaryMySqlIT extends OwnedNativeExport407Fixture {
    @BeforeEach @Override void prepare() throws Exception { super.prepare(); }
    // The fixture's inherited @AfterEach clears authentication and drops only its owned UUID database.
    @Test void missingCurrentExportSourceIsDeniedBeforePreviewWork() {
        var registry=new OperationRegistry(java.util.stream.Stream.of(
            ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
            ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())).flatMap(module->module.operations().stream()).toList());
        var authority=new NativeExportRequestAuthority(source,
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),policies,registry,
            new NativeExportDocuments(new tools.jackson.databind.ObjectMapper()),clock,java.time.ZoneOffset.UTC,records->{});
        var request=new NativeExportRequest("owned",10,List.of(new NativeExportRequest.Sheet("members","user",Map.of(),
            List.of(new NativeExportRequest.Column("ID","id",List.of(),Map.of())),null,Map.of())));
        var invoked=new java.util.concurrent.atomic.AtomicBoolean();
        var denied=assertThrows(org.springframework.security.access.AccessDeniedException.class,
            ()->authority.execute(com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.SYNC,request,
                context->{invoked.set(true);return true;}));
        assertInstanceOf(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence.SourceRejected.class,denied.getCause());
        assertFalse(invoked.get());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));
    }
    @Test void inactiveExpiredFutureAndMissingProfileNeverEnterCountPageOrExactReads() {
        for (long id=98101; id<=98105; id++) {
            user(id,"owned_boundary_"+id);
            jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(11,?,'ACTIVE','2000-01-01',FALSE)",id);
            if(id!=98105) jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(?,'TENANT',11,?,1)",id,"Owned boundary fixture");
        }
        jdbc.update("UPDATE tenant_user SET status='SUSPENDED' WHERE tenant_id=11 AND user_id=98102");
        jdbc.update("UPDATE tenant_user SET left_at='2001-01-01' WHERE tenant_id=11 AND user_id=98103");
        jdbc.update("UPDATE tenant_user SET joined_at='2099-01-01' WHERE tenant_id=11 AND user_id=98104");
        jdbc.update("UPDATE tenant_user SET left_at='2098-01-01' WHERE tenant_id=11 AND user_id=98101");
        var dataset=new NativeExportDatasetCatalog().require("user",false);
        var sheet=new NativeExportRequest.Sheet("members","user",Map.of("displayName","Owned boundary fixture"),List.of(
            new NativeExportRequest.Column("ID","id",List.of(),Map.of()),
            new NativeExportRequest.Column("Display","displayName",List.of(),Map.of())),null,Map.of());
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11");
        var condition=new PolicyModel.Equal(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),new PolicyModel.Text("11"));
        var action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((false)) + "|" + String.valueOf(("user-row"))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var now=clock.instant();var until=now.plusSeconds(60);
        var grant=new PolicyModel.Grant("owned-boundary","owned-source","7",scope,action,dataset.resource(),condition,now.minusSeconds(1),until);
        var policy=new PolicyModel.Policy("owned-broad",scope,action,dataset.resource(),PolicyModel.Effect.ALLOW,condition,Set.of());
        var request=new PolicyModel.Request("7",scope,scope,action,dataset.resource(),true,Map.of(),now);
        var plan=new SqlPolicyQueryCompiler().compile(request,List.of(grant),List.of(policy),List.of(),new SqlPolicyQueryCompiler.Bindings(dataset.scopeColumn(),dataset.factColumns(),dataset.schema()),until);
        var kernel=new JdbcNativeExportRows(source,clock,java.time.ZoneOffset.UTC);
        var transaction=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.executeWithoutResult(status->{
            assertEquals(1,kernel.countForBudget(dataset,sheet,11L,plan,10));
            var page=kernel.page(dataset,sheet,11L,plan,null,10,0);
            assertEquals(List.of(98101L),page.stream().map(JdbcNativeExportRows.Row::id).toList());
            assertEquals(Set.of("id","displayName"),page.getFirst().selected().keySet());
            assertEquals("Owned boundary fixture",page.getFirst().selected().get("displayName"));
            assertEquals(java.time.Instant.parse("2098-01-01T00:00:00Z"),page.getFirst().validUntil());
            assertEquals(List.of(98101L),kernel.exact(dataset,sheet,11L,plan,List.of(98101L,98102L,98103L,98104L,98105L)).stream().map(JdbcNativeExportRows.Row::id).toList());
        });
    }
}
