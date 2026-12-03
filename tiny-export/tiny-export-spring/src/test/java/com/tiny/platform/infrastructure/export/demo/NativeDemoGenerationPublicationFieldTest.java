package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real publication, current-fact mapping, field resolver and PDP; controlled JDBC, no database. */
class NativeDemoGenerationPublicationFieldTest {
    static final Instant NOW=Instant.parse("2026-11-10T00:00:00Z");
    static final Set<String> ALL=NativeDemoUsageDefinition.fields();
    static final Attribute RECENCY=new Attribute(Namespace.ENVIRONMENT,"recentTotp");
    @BeforeEach void transaction(){TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.initSynchronization();}
    @AfterEach void clear(){TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);}

    @ParameterizedTest @ValueSource(booleans={true,false})
    void unchangedOriginalProofsDoNotPreserveFieldsWhenTheirSourceStopsAllowing(boolean platform)throws Exception{
        var f=new Fixture(platform);
        var grants=List.of(f.grant("full",new Equal(RECENCY,new Text("RECENT")),ALL),f.grant("narrow",new Constant(true),Set.of("productCode")));
        var recent=f.context(grants,"RECENT",NOW.minusSeconds(1));f.publish(recent,true,1);
        var expired=f.context(grants,"EXPIRED",NOW.minusSeconds(3600));
        var row=new Request("7",f.scope,f.scope,f.action,"native-demo-usage-row",true,Map.of(RECENCY,new Text("EXPIRED")),NOW);
        assertEquals(Outcome.ALLOW,new PolicyDecisionPoint().evaluate(row,grants,List.of(),List.of(),Set.of()).outcome());
        f.publish(expired,false,1);
    }
    @Test void anotherRowsFieldSourceCannotSupplyThisRowsMissingFields()throws Exception{
        var f=new Fixture(true);
        f.publish(f.context(List.of(f.grant("row",new Equal(resource("id"),new Text("41")),Set.of("productCode")),
            f.grant("other-row",new Equal(resource("id"),new Text("42")),ALL)),"UNKNOWN",NOW),false,1);
    }
    @Test void independentSourcesMayContributeComplementaryFieldsForTheSameRowAndBothPhases()throws Exception{
        var f=new Fixture(true);var remaining=new HashSet<>(ALL);remaining.remove("productCode");
        f.publish(f.context(List.of(f.grant("code",new Constant(true),Set.of("productCode")),
            f.grant("rest",new Constant(true),remaining)),"UNKNOWN",NOW),true,1);
    }
    @Test void proposedAndActualSourcesCannotBeSplicedEvenWhenBothRowDecisionsAllow()throws Exception{
        var f=new Fixture(true);
        f.publish(f.context(List.of(f.grant("proposed",new Equal(resource("revision"),new Text("0")),ALL),
            f.grant("actual",new Equal(resource("revision"),new Text("1")),ALL)),"UNKNOWN",NOW),false,1);
    }
    @Test void noFieldRulesDoNotDefaultToAllDuringPublication()throws Exception{
        var f=new Fixture(true);var source=new SourceAuthorization("none",f.scope,f.action,"native-demo-usage-row",List.of());
        var grant=new Grant("none","none","7",f.scope,f.action,"native-demo-usage-row",new Constant(true),NOW.minusSeconds(1),NOW.plusSeconds(600),source);
        f.publish(f.context(List.of(grant),"UNKNOWN",NOW),false,1);
    }
    @Test void secondCurrentReadMustStillCoverEveryOriginallyStagedRow()throws Exception{
        var f=new Fixture(true);
        f.publish(f.context(List.of(f.grant("all",new Constant(true),ALL)),"UNKNOWN",NOW),false,0);
    }
    @Test void changedStoredFieldCannotReuseTheOriginalGenerationHash() throws Exception {
        var f = new Fixture(true);
        f.publish(f.context(List.of(f.grant("all", new Constant(true), ALL)), "UNKNOWN", NOW), false, 1, true);
    }
    @Test void fieldSnapshotCannotOutliveTheContributingRecencyFact()throws Exception{
        var f=new Fixture(true);
        var grants=List.of(f.grant("full",new Equal(RECENCY,new Text("RECENT")),ALL),f.grant("narrow",new Constant(true),Set.of("productCode")));
        var verified=NOW.minus(AuthenticationFreshnessPolicy.defaults().sensitiveTotp()).plusSeconds(1);
        var check=f.context(grants,"RECENT",verified).generationFieldCheck();
        f.clock.now=NOW.plusSeconds(2);
        assertThrows(AccessDeniedException.class,()->check.accept(phases()));
    }
    @Test void unrelatedOldTotpDoesNotImposeAnUnconfiguredFixedDeadline(){
        var f=new Fixture(true);
        var verified=NOW.minus(AuthenticationFreshnessPolicy.defaults().sensitiveTotp()).plusSeconds(1);
        var check=f.context(List.of(f.grant("all",new Constant(true),ALL)),"RECENT",verified).generationFieldCheck();
        f.clock.now=NOW.plusSeconds(2);
        assertDoesNotThrow(()->check.accept(phases()));
        assertDoesNotThrow(()->TransactionSynchronizationManager.getSynchronizations().forEach(sync->sync.beforeCommit(false)));
    }
    @Test void expiredFullFieldSourceCannotBeReplacedByALiveNarrowRowSource()throws Exception{
        var f=new Fixture(true);var original=f.grant("full",new Constant(true),ALL);
        var expiring=new Grant(original.id(),original.sourceId(),original.subjectId(),original.scope(),original.action(),original.resourceType(),
            original.condition(),original.startsAt(),NOW.plusSeconds(1),original.authorization());
        var grants=List.of(expiring,f.grant("narrow",new Constant(true),Set.of("productCode")));
        f.clock.now=NOW.plusSeconds(2);
        var row=new Request("7",f.scope,f.scope,f.action,"native-demo-usage-row",true,Map.of(),f.clock.instant());
        assertEquals(Outcome.ALLOW,new PolicyDecisionPoint().evaluate(row,grants,List.of(),List.of(),Set.of()).outcome());
        // The original-proof fence normally rejects this earlier. The final field boundary
        // independently rejects it too; a different live source cannot substitute its columns.
        f.publish(f.context(grants,"UNKNOWN",NOW),false,1);
    }
    @Test void fieldSnapshotCannotBeReusedByAnotherTransaction(){
        var f=new Fixture(true);var check=f.context(List.of(f.grant("all",new Constant(true),ALL)),"UNKNOWN",NOW).generationFieldCheck();
        TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.initSynchronization();
        assertThrows(AccessDeniedException.class,()->check.accept(phases()));
    }
    private static Attribute resource(String key){return new Attribute(Namespace.RESOURCE,key);}
    private static List<Map<Attribute,Value>> phases(){return List.of(Map.of(resource("revision"),new Text("0")),Map.of(resource("revision"),new Text("1")));}
    static final class MutableClock extends Clock {
        Instant now=NOW;public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}
    }
    static final class Fixture {
        final boolean platform;final Scope scope;final String action;final MutableClock clock=new MutableClock();
        final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        final NativeDemoUsageAuthority authority;final PolicyRelease release=new PolicyRelease(1,List.of(),List.of());
        final UUID generation=UUID.fromString("12845678-1234-1234-1234-123456789abc");
        Fixture(boolean platform){
            this.platform=platform;scope=new Scope(platform?ScopeKind.PLATFORM:ScopeKind.TENANT,platform?"platform":"11");
            action=registry.requireExecutionPoint("demo.usage.native."+(platform?"platform":"tenant")+".create").action();
            authority=new NativeDemoUsageAuthority(AuthenticationFreshnessPolicy.defaults(),mock(DataSource.class),mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class),registry,clock,ZoneOffset.UTC,ignored->{},(request,until)->until);
        }
        Grant grant(String id,Condition condition,Set<String> fields){
            var rules=new FieldAccess.Rules(Set.of(),fields);
            return new Grant(id,id,"7",scope,action,"native-demo-usage-row",condition,NOW.minusSeconds(1),NOW.plusSeconds(600),
                new SourceAuthorization(id,scope,action,"native-demo-usage-row",List.of(),rules));
        }
        NativeDemoUsageAuthority.Context context(List<Grant> grants,String state,Instant verified){
            var context=authority.new Context(7,platform?null:11L,platform,scope,release,release.compile(registry,Set.of()),grants,NOW.plusSeconds(600));
            var factor=new CredentialRealmProof(7,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_TOTP",verified,
                new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,platform?"PLATFORM":"TENANT",platform?null:11L,platform?null:11L,"1",Instant.EPOCH));
            context.delegatedFacts=new DelegatedExecutionFacts.Facts(7,platform?"PLATFORM":"TENANT",platform?null:11L,state,NOW.plusSeconds(600),NOW.plusSeconds(600),List.of(factor));
            context.originalSourceProof="previously-validated-proof";
            return context;
        }
        void publish(NativeDemoUsageAuthority.Context context,boolean allowed,int rows)throws Exception{
            publish(context, allowed, rows, false);
        }
        void publish(NativeDemoUsageAuthority.Context context, boolean allowed, int rows, boolean changed) throws Exception {
            var command=new NativeDemoUsageCommands.Generate(UUID.randomUUID(),LocalDate.of(2026,11,10),1,1,"NATIVE");
            var mapper = JsonMapper.builder().findAndAddModules().build();
            var usageRows = new JdbcNativeDemoUsageRows(mock(DataSource.class), mapper, authority, ignored -> {});
            var plan=new NativeDemoGenerationPlan(command,41,mapper);
            var state=new JdbcNativeDemoGenerationStore.State(generation,command.commandId(),7,platform?"PLATFORM":"TENANT",platform?null:11L,
                plan.inputHash(),NativeDemoGenerationPlan.definitionHash(),plan,1,"RUNNING",1,UUID.randomUUID(),NOW.plusSeconds(600),UUID.randomUUID(),1,NOW.plusSeconds(60));
            var row=mock(ResultSet.class);when(row.getLong("id")).thenReturn(41L);when(row.getLong("pbac_revision")).thenReturn(1L);
            var definition = plan.definition(0);
            var encoded = mapper.writeValueAsString(JdbcNativeDemoUsageRows.serial(definition.values()));
            var persisted = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals(persisted, usageRows.definitionHash(definition));
            for (var field : definition.values().entrySet()) {
                Object value = switch (field.getKey()) {
                    case "usageDate" -> java.sql.Date.valueOf((LocalDate) field.getValue());
                    case "metadata" -> mapper.writeValueAsString(field.getValue());
                    case "description" -> changed ? "Changed after staging" : field.getValue();
                    default -> field.getValue();
                };
                when(row.getObject(NativeDemoUsageDefinition.column(field.getKey()))).thenReturn(value);
            }
            when(row.getLong("tenant_id")).thenReturn(platform ? 0L : 11L);
            when(row.getLong("generation_lease_token")).thenReturn(1L);
            when(row.wasNull()).thenReturn(platform, false, false);
            when(row.getObject("tenant_id",Long.class)).thenReturn(platform?null:11L);
            when(row.getString("generation_id")).thenReturn(generation.toString());
            when(row.getString("pbac_generation_hash")).thenReturn(usageRows.definitionHash(definition));
            when(row.getString("product_code")).thenReturn("NATIVE");when(row.getString("status")).thenReturn("OK");when(row.getBoolean("is_billable")).thenReturn(true);
            try(var sql=mockConstruction(NamedParameterJdbcTemplate.class,(mock,construction)->{
                when(mock.getJdbcTemplate()).thenReturn(mock(JdbcTemplate.class));
                when(mock.queryForList(anyString(),anyMap())).thenReturn(List.of(Map.of("total",1L,"eligible",1L,"first_id",41L,"last_id",41L)));
                doAnswer(call->{String query=call.getArgument(0);Map<String,Object> bindings=call.getArgument(1);
                    assertTrue(query.endsWith("ORDER BY id FOR SHARE"));assertTrue(query.contains("WHERE generation_id=:generation"));
                    assertEquals(generation.toString(),bindings.get("generation"));
                    for(int n=0;n<rows;n++)call.<RowCallbackHandler>getArgument(2).processRow(row);return null;
                }).when(mock).query(anyString(),anyMap(),any(RowCallbackHandler.class));
            })){
                var publication=new JdbcNativeDemoGenerationPublication(mock(DataSource.class), usageRows);
                if(allowed)assertDoesNotThrow(()->publication.verifyHeld(context,state));
                else assertThrows(AccessDeniedException.class,()->publication.verifyHeld(context,state));
                verify(sql.constructed().getFirst()).queryForList(anyString(),anyMap());
                verify(sql.constructed().getFirst()).query(anyString(),anyMap(),any(RowCallbackHandler.class));
            }
        }
    }
}
