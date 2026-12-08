package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NativeGlobalIdentityFactsTest {
    static Stream<Object[]> targets(){return Stream.of(new Object[]{3296L,false,false},new Object[]{3296L,true,false},new Object[]{1481L,false,true});}
    @ParameterizedTest @MethodSource("targets")
    @SuppressWarnings({"unchecked","rawtypes"})
    void lockedTargetFlagsReachActualReadAuthorization(long id,boolean builtin,boolean owner) throws Exception {
        var authority=mock(NativeIdentityAuthority.class);
        when(authority.operationRegistry()).thenReturn(com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var context=mock(NativeIdentityAuthority.Context.class);
        var actor=NativeIdentityAuthority.Context.class.getDeclaredField("actor");actor.setAccessible(true);actor.set(context,1481L);
        when(authority.execute(anySet(),any())).thenAnswer(inv->((Function<NativeIdentityAuthority.Context,?>)inv.getArgument(1)).apply(context));
        var target=new NativeIdentityCommands.GlobalView(Long.toString(id),"1",new NativeIdentityCommands.Definition("test","TEST",true,true,true,true),builtin);
        var db=mock(JdbcTemplate.class);
        when(db.query(anyString(),any(RowMapper.class),eq(id))).thenReturn(List.of(target));
        var service=new JdbcNativeGlobalIdentities(mock(DataSource.class),authority,ignored->{},(user,by)->{});
        var field=JdbcNativeGlobalIdentities.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(service,db);
        assertEquals(target,service.read(id));
        var facts=org.mockito.ArgumentCaptor.forClass(Map.class);
        String readAction = com.tiny.platform.testsupport.OperationConfigurationFixture.load()
                .requireExecutionPoints(Set.of("identity.global.read")).action();
        verify(context).decide(eq(readAction), eq(Long.toString(id)), facts.capture(), isNull());
        assertEquals(new PolicyModel.Flag(builtin),facts.getValue().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin"))));
        assertEquals(new PolicyModel.Flag(true),facts.getValue().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled"))));
        assertEquals(new PolicyModel.Flag(owner),facts.getValue().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject"))));
        var current=new HashMap<PolicyModel.Attribute,PolicyModel.Value>((Map<PolicyModel.Attribute,PolicyModel.Value>)facts.getValue());
        current.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text("1481"));
        current.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text("PLATFORM"));
        var ordinary=new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text("1481")),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text("PLATFORM")),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new PolicyModel.Flag(false)),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(false))));
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var now=java.time.Instant.now();
        var grant=new PolicyModel.Grant("g","s","1481",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),
            ordinary,now.minusSeconds(1),now.plusSeconds(60),new PolicyModel.SourceAuthorization("proof",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),List.of()));
        var request=new PolicyModel.Request("1481",scope,scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),true,current,now);
        var decision=new com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint().evaluate(request,List.of(grant),List.of(),List.of(),Set.of());
        if(!builtin&&!owner)assertEquals(PolicyModel.Outcome.ALLOW,decision.outcome());
        else assertNotEquals(PolicyModel.Outcome.ALLOW,decision.outcome());
        verify(db,never()).update(anyString(),any(Object[].class));
    }
}
