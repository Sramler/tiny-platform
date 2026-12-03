package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The JDBC command's source set and exact PEP are tested separately from database isolation. */
class NativeIdentityEditReadBoundaryTest {
    @Test void editorReadUsesUpdateSourceAndExactTargetWithoutIndependentRead() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String update=registry.requireExecutionPoints(Set.of("identity.global.update")).action();
        var authority=mock(NativeIdentityAuthority.class);
        var context=mock(NativeIdentityAuthority.Context.class);
        when(authority.operationRegistry()).thenReturn(registry);
        when(authority.execute(anySet(),any())).thenAnswer(call->{
            assertEquals(Set.of(update),call.getArgument(0));
            return ((Function<NativeIdentityAuthority.Context,?>)call.getArgument(1)).apply(context);
        });
        var target=new NativeIdentityCommands.GlobalView("12","4",new NativeIdentityCommands.Definition("target","TARGET",true,true,true,true),false,false);
        when(context.editPresentation(target)).thenReturn(new NativeIdentityCommands.EditPresentation("AVAILABLE",Set.of("username")));
        try(var sql=mockConstruction(JdbcTemplate.class,(jdbc,construction)->{
            when(jdbc.query(anyString(),any(RowMapper.class),eq(12L))).thenReturn(List.of(target));
        })) {
            var globals=new JdbcNativeGlobalIdentities(mock(DataSource.class),authority,ignored->fail("Read must not audit mutation"),(id,actor)->fail("Read must not invalidate identity"));
            var result=globals.readForEdit(12);
            assertEquals("4",result.revision());assertEquals(target.definition(),result.definition());
            verify(context).decide(eq(update),eq("12"),argThat(facts->new PolicyModel.Text("12").equals(facts.get(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")))
                    &&!facts.containsKey(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256"))
                    &&!facts.containsKey(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision"))),eq("identity.global.edit-read"));
            verify(context,never()).decide(anyString(),anyString(),anyMap());
            verify(sql.constructed().getFirst()).query(contains("WHERE id=? FOR UPDATE"),any(RowMapper.class),eq(12L));
            verify(sql.constructed().getFirst(),never()).update(anyString(),any(Object[].class));
        }
    }
    @Test void tenantProfileEditorUsesOnlyEditForReadAndWriteAndChecksTheTenantTarget() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String edit=registry.requireExecutionPoints(Set.of("identity.tenant.profile.update")).action();
        var authority=mock(NativeIdentityAuthority.class);
        var context=mock(NativeIdentityAuthority.Context.class);
        org.springframework.test.util.ReflectionTestUtils.setField(context,"tenant",2L);
        org.springframework.test.util.ReflectionTestUtils.setField(context,"scopeType","TENANT");
        when(authority.operationRegistry()).thenReturn(registry);
        when(authority.execute(anySet(),any())).thenAnswer(call->{
            if(!Set.of(edit).equals(call.getArgument(0)))throw new org.springframework.security.access.AccessDeniedException("Missing source");
            return ((Function<NativeIdentityAuthority.Context,?>)call.getArgument(1)).apply(context);
        });
        var initial=new NativeIdentityCommands.View("12","4",new NativeIdentityCommands.Profile("Original",null,null));
        var updated=new NativeIdentityCommands.View("12","5",new NativeIdentityCommands.Profile("Updated",null,null));
        try(var sql=mockConstruction(JdbcTemplate.class,(jdbc,construction)->{
            when(jdbc.queryForList(contains("FROM `user`"),eq(Long.class),eq(12L))).thenReturn(List.of(12L));
            when(jdbc.queryForList(contains("FROM tenant_user"),eq(Long.class),eq(12L),eq(2L))).thenReturn(List.of(12L));
            when(jdbc.query(contains("user_scope_profile"),any(RowMapper.class),eq(12L),eq("TENANT:2")))
                .thenReturn(List.of(initial),List.of(initial),List.of(updated));
            when(jdbc.queryForObject(contains("SELECT status"),eq(String.class),eq(12L),eq(2L))).thenReturn("ACTIVE");
            when(jdbc.update(startsWith("UPDATE user_scope_profile"),any(Object[].class))).thenReturn(1);
        })) {
            var changes=new ArrayList<JdbcNativeIdentityProfiles.Mutation>();
            var profiles=new JdbcNativeIdentityProfiles(mock(DataSource.class),authority,changes::add);
            assertEquals(initial,profiles.readTenantForEdit(12));
            verify(context).decide(eq(edit),eq("12"),argThat(facts->
                new PolicyModel.Text("12").equals(facts.get(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"))) &&
                !facts.containsKey(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256"))),
                eq("identity.tenant.profile.update"));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.readTenant(12));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.readTenantForEdit(13));
            var command=new NativeIdentityCommands.ProfileUpdate(UUID.randomUUID(),12,"4",updated.profile());
            assertEquals(updated,profiles.updateTenant(command));
            assertEquals(1,changes.size());
            verify(context,times(2)).decide(eq(edit),eq("12"),argThat(facts->
                new PolicyModel.Text("5").equals(facts.get(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision")))));
            doThrow(new org.springframework.security.access.AccessDeniedException("Revoked")).when(authority).execute(eq(Set.of(edit)),any());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.readTenantForEdit(12));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.updateTenant(command));
            assertEquals(1,changes.size());
        }
    }
    @Test void sourceRevocationPreventsReadingTheTarget() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var authority=mock(NativeIdentityAuthority.class);when(authority.operationRegistry()).thenReturn(registry);
        when(authority.execute(anySet(),any())).thenThrow(new org.springframework.security.access.AccessDeniedException("revoked"));
        try(var sql=mockConstruction(JdbcTemplate.class)) {
            var globals=new JdbcNativeGlobalIdentities(mock(DataSource.class),authority,ignored->{},(id,actor)->{});
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->globals.readForEdit(12));
            verify(sql.constructed().getFirst(),never()).query(anyString(),any(RowMapper.class),anyLong());
        }
    }
}
