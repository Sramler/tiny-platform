package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

class JdbcAccountBaselineStoreTest {
    private static final String ACTION="test:baseline:read", RESOURCE="account";
    private static final PolicyModel.Attribute OWNER=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"owner");
    private final String condition=new String(new PolicyReleaseCodec().encodeCondition(new PolicyModel.Equal(OWNER,new PolicyModel.Text("11"))),StandardCharsets.UTF_8);
    private final FakeJdbc jdbc=new FakeJdbc();
    private OperationRegistry registry() {
        return new OperationRegistry(List.of(new OperationRegistry.Operation(ACTION,RESOURCE,Set.of("baseline.read"),new AttributeSchema(Map.of(OWNER,AttributeSchema.Type.TEXT)))));
    }
    private JdbcAccountBaselineStore configured() {
        jdbc.rules=List.of(Map.of("action",ACTION,"resource_type",RESOURCE,"condition_document",condition,"revision",1L));
        jdbc.heads=List.of(Map.of("revision",1L,"digest",JdbcAccountBaselineStore.digest(ACTION+"\t"+RESOURCE+"\t1\t"+condition+"\n"),"enabled",true));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        return new JdbcAccountBaselineStore(jdbc,registry());
    }
    @AfterEach void clear(){TransactionSynchronizationManager.setActualTransactionActive(false);}
    @Test void readsPersistedRulesAndLocksOnlyFamilyScopeRows() {
        var snapshot=configured().read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM);
        assertEquals(1,snapshot.revision());assertEquals(ACTION,snapshot.rules().getFirst().action());
        assertEquals("account-baseline:SELF_SERVICE:PLATFORM:1:"+jdbc.heads.getFirst().get("digest"),snapshot.proof());
        assertTrue(jdbc.sql.getFirst().contains("pbac_policy_head"));
        assertTrue(jdbc.sql.stream().skip(1).allMatch(sql->sql.contains("FOR SHARE")&&sql.contains("family")&&sql.contains("scope_type")));
        assertTrue(jdbc.args.stream().allMatch(args->Arrays.equals(new Object[]{"SELF_SERVICE","PLATFORM"},args)));
    }
    @Test void missingHeadCannotFallBackToJavaRules() {
        var store=configured();jdbc.heads=List.of();
        assertThrows(AccessDeniedException.class,()->store.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
    }
    @Test void alteredConditionsAndStaleRuleRevisionFailClosed() {
        var store=configured();jdbc.rules=List.of(Map.of("action",ACTION,"resource_type",RESOURCE,"condition_document",condition,"revision",2L));
        assertThrows(AccessDeniedException.class,()->store.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
        var altered=configured();jdbc.heads=List.of(Map.of("revision",1L,"digest","f".repeat(64),"enabled",true));
        assertThrows(AccessDeniedException.class,()->altered.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
    }
    @Test void currentBusinessTransactionIsRequiredBeforeSql() {
        var store=new JdbcAccountBaselineStore(jdbc,registry());
        assertThrows(IllegalStateException.class,()->store.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
        assertTrue(jdbc.sql.isEmpty());
    }
    @Test void unknownOperationAndResourceMismatchCannotBecomeABaselineGrant() {
        var store=configured();jdbc.rules=List.of(Map.of("action",ACTION,"resource_type","different","condition_document",condition,"revision",1L));
        assertThrows(AccessDeniedException.class,()->store.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
        var unknown=configured();jdbc.rules=List.of(Map.of("action","test:missing:read","resource_type",RESOURCE,"condition_document",condition,"revision",1L));
        assertThrows(IllegalArgumentException.class,()->unknown.read("SELF_SERVICE",PolicyModel.ScopeKind.PLATFORM));
    }
    private static final class FakeJdbc extends JdbcTemplate {
        List<Map<String,Object>> heads=List.of(),rules=List.of();
        final List<String> sql=new ArrayList<>();final List<Object[]> args=new ArrayList<>();
        @Override public List<Map<String,Object>> queryForList(String statement){sql.add(statement);return List.of(Map.of("epoch",1L));}
        @Override public <T> List<T> query(String statement,RowMapper<T> mapper,Object... arguments) {
            sql.add(statement);args.add(arguments);var result=new ArrayList<T>();
            for(var row:statement.contains("account_baseline_head")?heads:rules)try {
                ResultSet rs=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,values)->{
                    Object value=values==null?null:row.get(values[0]);
                    return switch(method.getName()) {case "getLong"->((Number)value).longValue();case "getString"->(String)value;case "getBoolean"->(Boolean)value;case "wasNull"->false;default->throw new UnsupportedOperationException(method.getName());};
                });
                result.add(mapper.mapRow(rs,result.size()));
            }catch(java.sql.SQLException error){throw new IllegalStateException(error);}
            return result;
        }
    }
}
