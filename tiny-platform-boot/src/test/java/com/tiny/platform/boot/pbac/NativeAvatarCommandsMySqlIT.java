package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcNativeAvatarCommands;
import java.time.*;
import java.util.*;
import java.nio.file.*;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
/** Explicit full canonical master plus owned 416 rehearsal, original materials and real current sources. */
class NativeAvatarCommandsMySqlIT extends NativeIdentityCommandsMySqlIT {
    JdbcNativeAvatarCommands avatars;OperationRegistry avatarRegistry;
    @BeforeEach void avatarFixture()throws Exception{
        var migration=new org.springframework.core.io.ClassPathResource("db/changelog/416-pbac-scoped-avatar.yaml");if(!migration.exists())throw new IllegalStateException("Installed native 416 migration required");
        var liquibase=new SpringLiquibase();liquibase.setDataSource(source);liquibase.setResourceLoader(new DefaultResourceLoader());liquibase.setChangeLog("classpath:db/changelog/416-pbac-scoped-avatar.yaml");liquibase.afterPropertiesSet();
        avatarRegistry=OperationRegistry.aggregate(List.of(new OperationRegistry.Module("existing",com.tiny.platform.testsupport.OperationConfigurationFixture.load().operations().stream().filter(o->ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-avatar"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations().stream().noneMatch(a->a.action().equals(o.action()))).toList()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-avatar"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-avatar"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
            boolean platform=operation.action().startsWith("platform:");long permission=980000+new ArrayList<>(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-avatar"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()).indexOf(operation);
            var existing=jdbc.queryForList("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=?",Long.class,operation.action(),platform?0:11);
            if(existing.isEmpty())jdbc.update("INSERT INTO permission(id,permission_code,permission_name,module_code,action_code,permission_type,enabled,tenant_id,built_in_flag,created_at,updated_at) VALUES(?,?,'Owned avatar','native-avatar',?,'BUTTON',TRUE,?,FALSE,NOW(),NOW())",permission,operation.action(),"avatar-"+permission,platform?null:11L);else{assertEquals(1,existing.size());permission=existing.getFirst();}
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?900002:900001,permission,platform?null:11L);
            long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,platform?900002:900001,permission);
            var condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("7"));
            jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,1)",rp,new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8));
        }
        policies=new JdbcPolicyReleaseStore(source,avatarRegistry,Set.of());publishAvatar(Map.of());
        avatars=new JdbcNativeAvatarCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new DataSourceTransactionManager(source),policies,avatarRegistry,clock,ZoneOffset.UTC,Duration.ofMinutes(5),records->{audit();decisions.add(records);},mutation->{audit();},(tenant,additional)->{},(request,until)->until);
    }
    @AfterEach void closeAvatar(){if(avatars!=null)avatars.close();}
    void publishAvatar(Map<String,PolicyModel.Condition> overrides){var rules=new ArrayList<PolicyModel.Policy>();for(var op:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-avatar"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){boolean platform=op.action().startsWith("platform:");rules.add(new PolicyModel.Policy("owned-"+op.action().replace(':','-'),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11"),op.action(),("scoped-user-avatar"),overrides.containsKey(op.action())?PolicyModel.Effect.DENY:PolicyModel.Effect.ALLOW,overrides.containsKey(op.action())?new PolicyModel.Not(overrides.get(op.action())):new PolicyModel.Constant(true),Set.of()));}long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);policies.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,rules,List.of()),"owned-avatar-rehearsal");}
    byte[] png()throws Exception{var image=new java.awt.image.BufferedImage(10,10,java.awt.image.BufferedImage.TYPE_INT_RGB);var output=new java.io.ByteArrayOutputStream();assertTrue(javax.imageio.ImageIO.write(image,"png",output));return output.toByteArray();}
    NativeAvatarCommands.Upload uploadCommand(String expected)throws Exception{var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();UUID command=UUID.randomUUID();byte[] bytes=png();var browser=new NativeAvatarCommands.Expected(Long.toString(original.subjectId()),original.scopeType(),original.scopeId()==null?null:original.scopeId().toString());var prepared=avatars.prepareUpload(new NativeAvatarCommands.PrepareUpload(command,expected,browser,"image/png",bytes));return new NativeAvatarCommands.Upload(command,prepared.previewId(),"image/png",bytes);}
    NativeAvatarCommands.Delete deleteCommand(String expected){var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();UUID command=UUID.randomUUID();var browser=new NativeAvatarCommands.Expected(Long.toString(original.subjectId()),original.scopeType(),original.scopeId()==null?null:original.scopeId().toString());var prepared=avatars.prepareDelete(new NativeAvatarCommands.PrepareDelete(command,expected,browser));return new NativeAvatarCommands.Delete(command,prepared.previewId());}
    @Test void avatarPreparedCommandRejectsAnotherScopeAtTheSameRevision()throws Exception{var tenantCommand=uploadCommand("0");avatars.uploadOwn(tenantCommand);original(null);var platformCommand=uploadCommand("0");avatars.uploadOwn(platformCommand);var first=avatars.readOwn();assertEquals("1",first.revision());avatars.closeOutput(first.outputLeaseId());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->avatars.uploadOwn(tenantCommand));var second=avatars.readOwn();assertEquals("1",second.revision());avatars.closeOutput(second.outputLeaseId());original(11L);var last=avatars.readOwn();assertEquals("1",last.revision());avatars.closeOutput(last.outputLeaseId());}
    @Test void avatarPreparedEpochCannotBeSilentlyRenewed()throws Exception{var command=uploadCommand("0");publishAvatar(Map.of());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->avatars.uploadOwn(command));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar",Integer.class));}
    @Test void ownAvatarPresenceRequiresSameScopeIntegrityAndPolicyWithoutAnOutputLease() throws Exception {
        assertFalse(avatars.hasOwnAvatar());
        avatars.uploadOwn(uploadCommand("0"));
        // Download leases are limited to two per subject. Metadata still succeeds with both occupied.
        var first = avatars.readOwn();
        var second = avatars.readOwn();
        try {
            assertTrue(avatars.hasOwnAvatar());
            original(null);
            assertFalse(avatars.hasOwnAvatar());
            original(11L);
        } finally {
            avatars.closeOutput(first.outputLeaseId());
            avatars.closeOutput(second.outputLeaseId());
        }
        String action = avatarRegistry.requireExecutionPoints(Set.of("avatar.read")).action();
        publishAvatar(Map.of(action, new PolicyModel.Constant(false)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class, avatars::hasOwnAvatar);
        publishAvatar(Map.of());
        jdbc.update("UPDATE user_scope_avatar SET content_sha256=REPEAT('0',64) WHERE user_id=7 AND scope_key='TENANT:11'");
        assertThrows(IllegalStateException.class, avatars::hasOwnAvatar);
    }
    @Test void avatarExactScopeTombstoneCasAndCurrentSourceReplay()throws Exception{
        var command=uploadCommand("0");assertFalse(avatars.readOwn().present());var tenant=avatars.uploadOwn(command);assertEquals("1",tenant.revision());assertTrue(tenant.present());assertEquals(tenant.contentSha256(),avatars.uploadOwn(command).contentSha256());
        original(null);assertFalse(avatars.readOwn().present());var platform=avatars.uploadOwn(uploadCommand("0"));assertEquals("PLATFORM",platform.scopeType());
        original(11L);assertEquals("TENANT",avatars.readOwn().scopeType());var absent=avatars.deleteOwn(deleteCommand("1"));assertFalse(absent.present());assertEquals("2",absent.revision());assertThrows(NativeAvatarCommands.Conflict.class,()->avatars.uploadOwn(command));assertEquals(1,jdbc.queryForObject("SELECT present FROM user_scope_avatar WHERE user_id=7 AND scope_key='PLATFORM'",Integer.class));
    }
    @Test void avatarSelfServiceSurvivesRoleRevocationButRejectsDisabledAccount()throws Exception{
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->avatars.readScoped(8));var command=uploadCommand("0");avatars.uploadOwn(command);revoke(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("avatar.write")).action()));assertEquals("1",avatars.uploadOwn(command).revision());jdbc.update("UPDATE user SET enabled=0 WHERE id=7");assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->avatars.uploadOwn(command));assertEquals("1",jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM user_scope_avatar WHERE scope_key='TENANT:11' AND user_id=7",String.class));
    }
    @Test void avatarDecisionOrMutationAuditFailureRollsBackBytesAndReceipt()throws Exception{
        var command=uploadCommand("0");failMutation.set(true);assertThrows(IllegalStateException.class,()->avatars.uploadOwn(command));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_avatar_command_receipt",Integer.class));failMutation.set(false);assertTrue(avatars.uploadOwn(command).present());
    }
    @Test void avatarActualAfterPdpRejectsStoredMutationDrift()throws Exception{
        publishAvatar(Map.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("avatar.write")).action()),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision")),new PolicyModel.Text("1"))));jdbc.execute("CREATE TRIGGER owned_avatar_drift BEFORE INSERT ON user_scope_avatar FOR EACH ROW SET NEW.revision=NEW.revision+1");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->avatars.uploadOwn(uploadCommand("0")));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar",Integer.class));
    }
    @Test void avatarOutputCheckpointRetainsOriginalSourceAndRejectsRevocationWithoutAmbientAuthentication()throws Exception{
        avatars.uploadOwn(uploadCommand("0"));var output=avatars.readScoped(7);assertNotNull(output.outputLeaseId());
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();requestScope.close();requestScope=null;org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        avatars.checkpointOutput(output.outputLeaseId());assertNull(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());assertNull(com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=900001 AND p.permission_code=?",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("avatar.read")).action()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->avatars.checkpointOutput(output.outputLeaseId()));assertNull(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());
    }
    @Test void avatarOutputCannotSubstituteNewSourceAfterOriginalGrantGenerationChanges()throws Exception{
        avatars.uploadOwn(uploadCommand("0"));var output=avatars.readScoped(7);
        jdbc.update("UPDATE role_assignment SET end_time=DATE_SUB(end_time,INTERVAL 1 DAY) WHERE role_id=900001");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->avatars.checkpointOutput(output.outputLeaseId()));
    }

}
