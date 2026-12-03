package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real instantiation/source writer and transaction callbacks with recording JDBC; not a MySQL concurrency proof. */
class NativeTenantBaselineExplicitGrantTest {
    private record Write(String sql,List<Object> values) {}
    private final List<Write> writes=new ArrayList<>();
    private final AtomicLong sequence=new AtomicLong(100);
    private final ObjectMapper mapper=new ObjectMapper();
    private final OperationRegistry registry=new OperationRegistry(List.of(
        new OperationRegistry.Operation("sample:item:read","sample-item",Set.of("sample.read"),new AttributeSchema(Map.of())),
        new OperationRegistry.Operation("access:grant-condition:write","permission-grant-condition",Set.of("role.grant-condition.write"),new AttributeSchema(Map.of()))),
        "native-test",Set.of("sample:item:read","access:grant-condition:write"));

    @ParameterizedTest @ValueSource(booleans={false,true})
    void onlyExplicitGrantsProduceSourcesAndRequirementsKeepTheirOwnMeaning(boolean grant) {
        var manager=new RecordingTransactions();
        execute(grant,manager,()->{});
        assertTrue(manager.committed);assertFalse(manager.rolledBack);
        assertEquals(grant?1:0,matching("INSERT INTO role_permission(").size());
        assertEquals(grant?1:0,matching("INSERT INTO pbac_source_authorization_receipt(").size());
        assertEquals(grant?1:0,matching("INSERT INTO pbac_source_authorization(").size());
        assertTrue(writes.stream().noneMatch(w->w.sql().contains("role_navigation_grant")));
        var requirements=matching("INSERT INTO menu_permission_requirement(");
        assertEquals(2,requirements.size());
        assertEquals(0,requirements.get(0).values().get(2));assertEquals(false,requirements.get(0).values().get(5));
        assertEquals(2,requirements.get(1).values().get(2));assertEquals(true,requirements.get(1).values().get(5));
        if(grant){
            assertFalse(mapper.readTree((String)matching("INSERT INTO pbac_grant_condition(").getFirst().values().get(1)).get("value").asBoolean());
            var receipt=matching("INSERT INTO pbac_source_authorization_receipt(").getFirst().values();
            assertEquals("TENANT",receipt.get(6));assertEquals("23",receipt.get(7));
            assertEquals("sample:item:read",receipt.get(8));assertEquals(7L,receipt.get(12));
            assertTrue(((String)receipt.get(14)).startsWith("template:41:3:"+"a".repeat(64)+":"));
        }
        var provenance=matching("INSERT INTO pbac_tenant_baseline(").getFirst().values();
        assertEquals(41L,provenance.get(1));assertEquals(3,provenance.get(2));assertEquals("a".repeat(64),provenance.get(3));
    }

    @Test void authorityIsRecheckedBeforeCommitAndFailureRollsBackTheWholeInstantiation() {
        var manager=new RecordingTransactions();var checks=new AtomicInteger();
        assertThrows(AccessDeniedException.class,()->execute(true,manager,()->{
            if(checks.incrementAndGet()==2)throw new AccessDeniedException("source revoked");
        }));
        assertEquals(2,checks.get());assertTrue(manager.rolledBack);assertFalse(manager.committed);
    }

    private void execute(boolean grant,RecordingTransactions manager,JdbcTenantBaselineInstantiation.Authority authority) {
        var templatePayload=new HashMap<String,Object>();
        templatePayload.put("schemaVersion",1);templatePayload.put("templateKind","TENANT_BASELINE");
        templatePayload.put("roles",List.of(Map.of("code","ROLE_TEST_ADMIN","name","Test","description","","initialAdministrator",true,
            "grants",grant?List.of(Map.of("action","sample:item:read","condition",Map.of("kind","constant","value",false))):List.of())));
        templatePayload.put("policies",List.of(Map.of("id","read","action","sample:item:read","effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of())));
        templatePayload.put("carriers",List.of(Map.of("key","page","type","menu","parentKey","","definition",Map.of("name","Page","path","/sample","enabled",true),
            "requirements",List.of(Map.of("group",0,"action","sample:item:read","negated",false),Map.of("group",2,"action","sample:item:read","negated",true)))));
        var payload=new TenantBaselineTemplateValidator(registry,mapper).validate("test",templatePayload);
        var snapshot=new NativeTenantBaseline.Snapshot("41","3","test","a".repeat(64),payload);
        var templates=mock(NativeTenantBaseline.class);
        when(templates.lock("41","3",snapshot.sha256())).thenReturn(snapshot);
        when(templates.policies(snapshot,23)).thenReturn(List.of(new PolicyModel.Policy("read",
            new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"23"),"sample:item:read","sample-item",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())));
        try(var jdbc=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(invocation->{
            Object[] args=invocation.getArguments();String method=invocation.getMethod().getName();
            if(method.equals("queryForObject"))return 7L;
            if(method.equals("queryForList")){
                String sql=(String)args[0];
                if(sql.startsWith("SELECT id FROM tenant "))return List.of(Map.of("id",23L));
                if(sql.contains("FROM pbac_grant_condition c"))return List.of(Map.of("condition_document",
                    matching("INSERT INTO pbac_grant_condition(").getFirst().values().get(1),"revision",0L,"binding_generation",1L,"condition_generation",1L));
                return List.of();
            }
            if(method.equals("update")){
                if(args[0] instanceof String sql){writes.add(new Write(sql,Arrays.asList(Arrays.copyOfRange(args,1,args.length))));return 1;}
                var connection=mock(Connection.class);var statement=mock(PreparedStatement.class);var parameters=new TreeMap<Integer,Object>();
                doAnswer(call->{parameters.put(call.getArgument(0),call.getArgument(1));return null;}).when(statement).setObject(anyInt(),any());
                when(connection.prepareStatement(anyString(),anyInt())).thenAnswer(call->{writes.add(new Write(call.getArgument(0),new ArrayList<>()));return statement;});
                ((PreparedStatementCreator)args[0]).createPreparedStatement(connection);
                writes.getLast().values().addAll(parameters.values());
                ((KeyHolder)args[1]).getKeyList().add(Map.of("id",sequence.incrementAndGet()));return 1;
            }
            return RETURNS_DEFAULTS.answer(invocation);
        }))){
            var commands=new JdbcTenantBaselineInstantiation(mock(DataSource.class),templates,mapper,registry);
            var transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            transaction.execute(status->commands.instantiate(23,9,snapshot,authority));
            verify(templates).lock("41","3",snapshot.sha256());
        }
    }

    private List<Write> matching(String prefix){return writes.stream().filter(w->w.sql().startsWith(prefix)).toList();}
    private static final class RecordingTransactions extends AbstractPlatformTransactionManager {
        boolean committed,rolledBack;
        @Override protected Object doGetTransaction(){return new Object();}
        @Override protected void doBegin(Object transaction,TransactionDefinition definition){}
        @Override protected void doCommit(DefaultTransactionStatus status){committed=true;}
        @Override protected void doRollback(DefaultTransactionStatus status){rolledBack=true;}
    }
}
