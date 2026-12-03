package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.application.service.RolePermissionChanges;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real command adapter + ceiling kernel; fake transaction/JDBC, no dev database writes. */
class GrantConditionRangeEnforcementTest {
    static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final String ACTION="business:item:read",RESOURCE="item",TRUE="{\"kind\":\"constant\",\"value\":true}";
    static final Attribute OWNER=new Attribute(Namespace.RESOURCE,"ownerId");
    static class Transactions extends AbstractPlatformTransactionManager {int commits,rollbacks;protected Object doGetTransaction(){return new Object();}protected void doBegin(Object t,TransactionDefinition d){}protected void doCommit(DefaultTransactionStatus s){commits++;}protected void doRollback(DefaultTransactionStatus s){rollbacks++;}}
    @AfterEach void clear(){SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void outOfRangeRefusesBeforeAnySqlMutation(){run("8",false);}
    @Test void withinAssociatedCeilingUsesExistingAtomicSourceActivation(){run("7",true);}
    @Test void mixedBatchSignalsWholeTransactionRollbackAfterFirstValidGrant(){run("7",false,true);}
    void run(String proposedOwner,boolean allowed){run(proposedOwner,allowed,false);}
    @SuppressWarnings("unchecked") void run(String proposedOwner,boolean allowed,boolean mixed){
        TenantContext.setActiveScopeType("PLATFORM");SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,null,"issuer",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));
        var conditionCodec=new PolicyReleaseCodec();String proposed=new String(conditionCodec.encodeCondition(new Equal(OWNER,new Text(proposedOwner))),java.nio.charset.StandardCharsets.UTF_8);
        var limitCodec=new GrantAuthorityLimitsCodec();String limits=limitCodec.encode(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(ACTION,RESOURCE,new Equal(OWNER,new Text("7"))))));
        var authorization=new SourceAuthorization("bounded",SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),List.of());
        String authorizationDocument=new String(conditionCodec.encodeSourceAuthorization(authorization),java.nio.charset.StandardCharsets.UTF_8);
        var source=new PlatformRoleGrantReader.GrantView(1,1040,1,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),NOW.minusSeconds(1),NOW.plusSeconds(60),101,TRUE,authorizationDocument);
        var registry=new OperationRegistry(java.util.stream.Stream.concat(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.grant-condition.read","role.grant-condition.write")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations().stream(),java.util.stream.Stream.of(new OperationRegistry.Operation(ACTION,RESOURCE,Set.of("item.read"),new AttributeSchema(Map.of(OWNER,AttributeSchema.Type.TEXT))))).toList());
        var release=mock(JdbcPolicyReleaseStore.class);when(release.readActiveForExecution()).thenReturn(new PolicyRelease(15,List.of(),List.of()));
        var tx=new Transactions();var changes=mock(RolePermissionChanges.class);var writes=new ArrayList<String>();var audits=new ArrayList<PbacExecutionService.AuditRecord>();var inserted=new java.util.HashMap<Long,Long>();
        try(var pip=TrustedRiskFactsPip.bind(mock(TrustedRiskFactsPort.class));
            var jdbc=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
                if(call.getArguments().length==0||!(call.getArgument(0) instanceof String sql))return RETURNS_DEFAULTS.answer(call);
                if(call.getMethod().getName().equals("update")){writes.add(sql);if(sql.startsWith("INSERT INTO role_permission")){Object[]args=(Object[])call.getRawArguments()[1];long permission=((Number)args[2]).longValue();inserted.put(permission,(long)inserted.size()+1);}return 1;}
                if(call.getMethod().getName().equals("queryForObject")){if(sql.startsWith("SELECT condition_document"))return TRUE;return sql.startsWith("SELECT generation")?0L:1L;}
                if(call.getMethod().getName().equals("queryForList")){
                    if(sql.startsWith("SELECT id FROM role WHERE"))return List.of(Map.of("id",9L));
                    if(sql.startsWith("SELECT permission_code"))return List.of(Map.of("permission_code",ACTION));
                    if(sql.startsWith("SELECT rp.permission_id"))return List.of(Map.of("receipt_id","bounded","condition_generation",1));
                    if(sql.startsWith("SELECT l.document"))return List.of(Map.of("document",limits,"document_sha256",JdbcGrantAuthorityLimitsStore.hash(limits)));
                    if(sql.startsWith("SELECT rp.id,c.condition_document")){Object[]args=(Object[])call.getRawArguments()[1];Long id=inserted.get(((Number)args[1]).longValue());return id==null?List.of():List.of(Map.of("id",id,"revision",0L,"condition_document",proposed));}
                    if(sql.contains("SELECT c.condition_document,c.revision"))return List.of(Map.of("condition_document",proposed,"revision",0L,"binding_generation",1L,"condition_generation",1L));
                    return List.of();
                }return RETURNS_DEFAULTS.answer(call);
            }));
            var fence=mockConstruction(JdbcPlatformRoleGrantFence.class,(mock,context)->when(mock.execute(anyLong(),anyString(),any())).thenAnswer(call->((Function<JdbcPlatformRoleGrantFence.Sources,Object>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(source),NOW,NOW.plusSeconds(60)))));
            var pep=mockConstruction(PbacExecutionService.class,(mock,context)->when(mock.execute(any(),any())).thenAnswer(call->((Supplier<?>)call.getArgument(1)).get()))){
            var commands=new JdbcGrantConditionCommands(mock(DataSource.class),tx,release,registry,changes,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),audits::add,m->{});
            var command=new GrantConditionCommand(UUID.randomUUID(),"ABSENT",proposed);
            Runnable operation=()->{
                if(!mixed)commands.write(9,20721,command);
                else commands.writeBatch(9,new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand(UUID.randomUUID(),List.of(
                    new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(20721,"ABSENT",proposed),
                    new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(20722,"ABSENT",new String(conditionCodec.encodeCondition(new Equal(OWNER,new Text("8"))),java.nio.charset.StandardCharsets.UTF_8))),List.of()));
            };
            if(allowed){assertDoesNotThrow(operation::run);assertEquals(1,tx.commits);assertEquals(0,tx.rollbacks);verify(changes).change(eq(9L),any());assertTrue(writes.stream().anyMatch(s->s.startsWith("INSERT INTO pbac_source_authorization_receipt")));}
            else{assertThrows(AccessDeniedException.class,operation::run);assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);if(mixed){assertFalse(writes.isEmpty());verify(changes).change(eq(9L),any());}else{assertTrue(writes.isEmpty());verifyNoInteractions(changes);}assertEquals("GRANT_RANGE_EXCEEDED",audits.getLast().decision().reason());}
        }
    }
}
