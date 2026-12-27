package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated JDBC contract tests. No real database or business grants are created. */
class JdbcOperationConfigurationTest {
    private static final String ACTION="test:configured:read", OTHER="test:configured:other", RESOURCE="object";
    private static final PolicyModel.Attribute ID=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id");
    private static final AttributeSchema SCHEMA=new AttributeSchema(Map.of(ID,AttributeSchema.Type.TEXT));
    private final FakeJdbc jdbc=new FakeJdbc();
    private JdbcOperationConfiguration reader(Set<String> points) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        return new JdbcOperationConfiguration(jdbc,new TransactionTemplate(),List.of(new ExecutionContract.Module("test-owner",List.of(new ExecutionContract(RESOURCE,points,SCHEMA)))));
    }
    private void configure(long revision,String action,AttributeSchema schema,Set<String> points) {
        jdbc.definitions=List.<Object[]>of(new Object[]{action,RESOURCE,JdbcOperationConfiguration.attributes(schema),revision,false,null});
        jdbc.bindings=points.stream().sorted().map(point->new Object[]{point,action,revision}).toList();
        head(revision);
    }
    private void head(long revision) {
        var text=new StringBuilder();
        for(var row:jdbc.definitions){text.append(row[0]).append('\t').append(row[1]).append('\t').append(row[3]).append('\t').append(row[4]).append('\t').append(row[2]);if(row[5]!=null)text.append('\t').append(row[5]);text.append('\n');}
        for(var row:jdbc.bindings)text.append(row[0]).append('\t').append(row[1]).append('\t').append(row[2]).append('\n');
        jdbc.heads=List.of(Map.of("revision",revision,"digest",JdbcOperationConfiguration.sha(text.toString()),"enabled",true));
    }
    @AfterEach void clear(){if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);}
    @Test void historicalCrudAcceptsOnlyTheFrozenExecutionSchemas() {
        var archived = com.tiny.platform.testsupport.OperationConfigurationFixture.historicalCrud();
        JdbcOperationConfiguration.verifyHistoricalCrudSchemas(archived);
        assertThrows(IllegalStateException.class, () -> JdbcOperationConfiguration.verifyHistoricalCrudSchemas(
            com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
        var changes = new ArrayList<>(archived.operations());
        var first = changes.removeFirst();
        assertThrows(IllegalStateException.class,
            () -> JdbcOperationConfiguration.verifyHistoricalCrudSchemas(new OperationRegistry(changes)));
        changes.add(new OperationRegistry.Operation(first.action(), "other-resource", first.executionPoints(),
            first.attributeSchema(), first.fieldCapabilities()));
        assertThrows(IllegalStateException.class,
            () -> JdbcOperationConfiguration.verifyHistoricalCrudSchemas(new OperationRegistry(changes)));
    }
    @Test void historicalCrudRejectsUnrelatedActionSplitEvenWithIdenticalFields() {
        var archived = com.tiny.platform.testsupport.OperationConfigurationFixture.historicalCrud();
        var navigation = archived.requireAction("navigation:menu:read");
        var changes = new ArrayList<>(archived.operations());
        assertTrue(changes.remove(navigation));
        for (String point : navigation.executionPoints()) {
            changes.add(new OperationRegistry.Operation("navigation:menu:" + point.substring(point.lastIndexOf('.') + 1),
                    navigation.resourceType(), Set.of(point), navigation.attributeSchema(), navigation.fieldCapabilities()));
        }
        var split = new OperationRegistry(changes);
        assertThrows(IllegalStateException.class, () -> JdbcOperationConfiguration.verifyHistoricalCrudSchemas(split));
    }

    @Test void missingOrDisabledConfigurationDoesNotUseCodePermissions() {
        var reader=reader(Set.of("object.read"));
        assertThrows(IllegalStateException.class,reader::get);
        jdbc.heads=List.of(Map.of("revision",1L,"digest","a".repeat(64),"enabled",false));
        assertThrows(IllegalStateException.class,reader::get);
    }
    @Test void revisionReloadsChangedPermissionMappingInTheSameReader() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));var reader=reader(Set.of("object.read"));
        var before=reader.get();assertEquals(ACTION,before.requireExecutionPoint("object.read").action());
        assertSame(before,reader.get());
        configure(2,OTHER,SCHEMA,Set.of("object.read"));var after=reader.get();
        assertEquals(OTHER,after.requireExecutionPoint("object.read").action());
        assertNotEquals(before.configurationVersion(),after.configurationVersion());
        assertThrows(IllegalArgumentException.class,()->after.requireAction(ACTION));
        for(int i=0;i<jdbc.headReads.size();i+=2){assertTrue(jdbc.headReads.get(i).contains("pbac_policy_head"));assertTrue(jdbc.headReads.get(i+1).contains("operation_configuration_head"));}
    }
    @Test void oneLockedSnapshotIsReusedOnlyWithinItsOwningTransaction() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));var reader=reader(Set.of("object.read"));
        TransactionSynchronizationManager.initSynchronization();
        var first=reader.get();int queries=jdbc.headReads.size();
        for(int i=0;i<100;i++)assertSame(first,reader.get());
        assertEquals(queries,jdbc.headReads.size(),"Repeated fact/type lookups must not repeat locked SQL");
        TransactionSynchronizationManager.clearSynchronization();
        configure(2,OTHER,SCHEMA,Set.of("object.read"));
        TransactionSynchronizationManager.initSynchronization();
        assertEquals(OTHER,reader.get().requireExecutionPoint("object.read").action());
        TransactionSynchronizationManager.clearSynchronization();
    }
    @Test void changedPayloadWithoutMatchingDigestIsRejected() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));
        jdbc.heads=List.of(Map.of("revision",1L,"digest","f".repeat(64),"enabled",true));
        assertThrows(IllegalStateException.class,reader(Set.of("object.read"))::get);
    }
    @Test void tenantTemplateEligibilityIsExplicitVersionedData() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));var reader=reader(Set.of("object.read"));
        assertFalse(reader.get().allowsTenantTemplate(ACTION));
        configure(2,ACTION,SCHEMA,Set.of("object.read"));jdbc.definitions.getFirst()[4]=true;head(2);
        assertTrue(reader.get().allowsTenantTemplate(ACTION));
    }
    @Test void partialDefinitionOrBindingRevisionIsRejected() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));
        jdbc.bindings=List.<Object[]>of(new Object[]{"object.read",ACTION,2L});head(1);
        assertThrows(IllegalStateException.class,reader(Set.of("object.read"))::get);
        configure(1,ACTION,SCHEMA,Set.of("object.read"));
        jdbc.definitions=List.<Object[]>of(new Object[]{ACTION,RESOURCE,JdbcOperationConfiguration.attributes(SCHEMA),2L,false,null});head(1);
        assertThrows(IllegalStateException.class,reader(Set.of("object.read"))::get);
    }
    @Test void configuredTypesCannotDisagreeWithTrustedObjectFacts() {
        configure(1,ACTION,new AttributeSchema(Map.of(ID,AttributeSchema.Type.FLAG)),Set.of("object.read"));
        assertThrows(IllegalArgumentException.class,reader(Set.of("object.read"))::get);
    }
    @Test void oneExecutionContractCannotBeSplitAcrossDifferentPermissions() {
        jdbc.definitions=List.of(new Object[]{OTHER,RESOURCE,JdbcOperationConfiguration.attributes(SCHEMA),1L,false,null},new Object[]{ACTION,RESOURCE,JdbcOperationConfiguration.attributes(SCHEMA),1L,false,null});
        jdbc.bindings=List.of(new Object[]{"object.first",ACTION,1L},new Object[]{"object.second",OTHER,1L});head(1);
        assertThrows(IllegalArgumentException.class,reader(Set.of("object.first","object.second"))::get);
    }
    @Test void unknownOrMissingExecutablePointsAreRejected() {
        configure(1,ACTION,SCHEMA,Set.of("unknown.read"));
        assertThrows(IllegalArgumentException.class,reader(Set.of("object.read"))::get);
        configure(1,ACTION,SCHEMA,Set.of("object.read","unknown.read"));
        assertThrows(IllegalArgumentException.class,reader(Set.of("object.read"))::get);
    }
    @Test void unsupportedFieldCapabilitiesCannotBeIntroducedByConfiguration() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));
        jdbc.definitions.getFirst()[5]=JdbcOperationConfiguration.fields(new FieldAccess.Capabilities(Set.of("name"),Set.of()));head(1);
        assertThrows(IllegalArgumentException.class,reader(Set.of("object.read"))::get);
    }
    @Test void fieldCapabilityPayloadChangeWithoutMatchingDigestIsRejected() {
        configure(1,ACTION,SCHEMA,Set.of("object.read"));
        jdbc.definitions.getFirst()[5]=JdbcOperationConfiguration.fields(new FieldAccess.Capabilities(Set.of("name"),Set.of()));
        assertThrows(IllegalStateException.class,reader(Set.of("object.read"))::get);
    }
    private static final class FakeJdbc extends JdbcTemplate {
        List<Map<String,Object>> heads=List.of();List<Object[]> definitions=List.of(),bindings=List.of();
        final List<String> headReads=new ArrayList<>();
        @Override public List<Map<String,Object>> queryForList(String sql){headReads.add(sql);return sql.contains("pbac_policy_head")?List.of(Map.of("epoch",1L)):heads;}
        @Override public <T> List<T> query(String sql,RowMapper<T> mapper) {
            var result=new ArrayList<T>();
            for(var row:sql.contains("operation_definition")?definitions:bindings)try {
                ResultSet rs=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,args)->switch(method.getName()){
                    case "getString"->(String)row[((Integer)args[0])-1];case "getLong"->((Number)row[((Integer)args[0])-1]).longValue();case "getBoolean"->(Boolean)row[((Integer)args[0])-1];default->throw new UnsupportedOperationException(method.getName());
                });
                result.add(mapper.mapRow(rs,result.size()));
            }catch(java.sql.SQLException invalid){throw new IllegalStateException(invalid);}
            return result;
        }
    }
}
