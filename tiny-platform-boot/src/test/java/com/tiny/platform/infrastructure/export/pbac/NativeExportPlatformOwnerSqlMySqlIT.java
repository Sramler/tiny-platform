package com.tiny.platform.infrastructure.export.pbac;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import static org.junit.jupiter.api.Assertions.*;
/** Actual SQL compiler/current row kernel and typed PDP agreement, not whole delegation/HTTP-chain evidence. */
class NativeExportPlatformOwnerSqlMySqlIT extends NativeExport407MySqlRehearsalIT {
 @Test void platformOwnerLiteralMatchesSqlAndTypedPdpWithoutForeignRowsOrEpochBypass()throws Exception{
  for(long id:List.of(98001L,98002L,98003L))jdbc.update("INSERT INTO demo_export_usage(id,tenant_id,usage_date,product_code,product_name,usage_qty,unit,unit_price,amount) VALUES(?,?,'2026-10-09','owned_scope','Owned scope',1,'req',1,1)",id,id==98001?null:id==98002?11L:22L);
  var dataset=new NativeExportDatasetCatalog().require("demo_export_usage",true);assertEquals("r.native_owner_key",dataset.factColumns().get(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId")))))));assertEquals(AttributeSchema.Type.TEXT,dataset.schema().attributes().get(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId")))))));
  assertEquals(39,dataset.fields().size());var fields=dataset.fields().keySet();assertTrue(fields.contains("recordTenantId"));assertFalse(fields.contains("password"));
  var sheet=new NativeExportRequest.Sheet("owned","demo_export_usage",Map.of("productCode","owned_scope"),List.of(new NativeExportRequest.Column("ID","id",List.of(),Map.of()),new NativeExportRequest.Column("Owner","recordTenantId",List.of(),Map.of())),null,Map.of());
  assertThrows(IllegalArgumentException.class,()->dataset.validate(new NativeExportRequest.Sheet("bad","demo_export_usage",Map.of(),List.of(new NativeExportRequest.Column("Secret","password",List.of(),Map.of())),null,Map.of())));
  var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");var condition=new PolicyModel.Equal(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),new PolicyModel.Text("platform"));var action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("usage-row"))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var now=clock.instant();var until=now.plusSeconds(30);
  var grant=new PolicyModel.Grant("owned-original","owned-original-source","7",scope,action,dataset.resource(),condition,now.minusSeconds(1),until);
  var policy=new PolicyModel.Policy("owned-platform-owner",scope,action,dataset.resource(),PolicyModel.Effect.ALLOW,condition,Set.of());
  var request=new PolicyModel.Request("7",scope,scope,action,dataset.resource(),true,Map.of(),now);
  var plan=new SqlPolicyQueryCompiler().compile(request,List.of(grant),List.of(policy),List.of(),new SqlPolicyQueryCompiler.Bindings(dataset.scopeColumn(),dataset.factColumns(),dataset.schema()),until);
  var kernel=new JdbcNativeExportRows(source,clock,java.time.ZoneOffset.UTC);
  ownedTx().executeWithoutResult(status->{
   var actual=kernel.page(dataset,sheet,null,plan,null,16,0);assertEquals(List.of(98001L),actual.stream().map(JdbcNativeExportRows.Row::id).toList());assertEquals(new PolicyModel.Text("platform"),actual.getFirst().facts().get(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId")))))));assertTrue(actual.getFirst().revision()>0);
   for(long id:List.of(98001L,98002L,98003L)){var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),new PolicyModel.Text(id==98001?"platform":id==98002?"11":"22"));var decision=new PolicyDecisionPoint().evaluate(new PolicyModel.Request("7",scope,scope,action,dataset.resource(),true,facts,now),List.of(grant),List.of(policy),List.of(),Set.of());assertEquals(id==98001?PolicyModel.Outcome.ALLOW:PolicyModel.Outcome.NOT_APPLICABLE,decision.outcome());}
   assertEquals(List.of(98001L),kernel.exact(dataset,sheet,null,plan,List.of(98001L,98002L,98003L)).stream().map(JdbcNativeExportRows.Row::id).toList());
   kernel.requireRevisions(dataset.key(),null,Map.of(98001L,actual.getFirst().revision()));
  });
  long previous=jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='demo_export_usage' AND scope_key='PLATFORM'",Long.class);
  jdbc.update("UPDATE demo_export_usage SET amount=2,pbac_revision=pbac_revision+1 WHERE id=98001 AND pbac_revision=1");assertTrue(jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='demo_export_usage' AND scope_key='PLATFORM'",Long.class)>previous);
  assertThrows(IllegalStateException.class,()->ownedTx().executeWithoutResult(status->kernel.requireRevisions(dataset.key(),null,Map.of(98001L,1L))));
 }
}
