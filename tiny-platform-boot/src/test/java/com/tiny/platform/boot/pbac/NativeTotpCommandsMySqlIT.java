package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.core.oauth.security.TotpService;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcNativeTotpCommands;
import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator;
import org.apache.commons.codec.binary.Base32;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assertions.*;

/** Actual complete master gate: 408 include must exist; no standalone manual migration fallback. */
class NativeTotpCommandsMySqlIT extends OwnedNativeIdentityCommandFixture {
    static final String SECRET="JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    JdbcNativeTotpCommands totp;long global;boolean expireAtAudit;
    MutableClock testClock=new MutableClock();
    @BeforeEach @Override void prepare() throws Exception {
        clock=testClock;super.prepare();
        for(var op:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-totp"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())if(op.action().startsWith("system:")){
            var ids=jdbc.queryForList("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=11",Long.class,op.action());
            long p=ids.isEmpty()?901000+new ArrayList<>(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-totp"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()).indexOf(op):ids.getFirst();
            if(ids.isEmpty())jdbc.update("INSERT INTO permission(id,permission_code,permission_name,module_code,action_code,permission_type,enabled,tenant_id,built_in_flag,created_at,updated_at) VALUES(?,?,'Owned TOTP','native-totp',?,'BUTTON',TRUE,11,FALSE,NOW(),NOW())",p,op.action(),"owned-"+p);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(900001,?,11)",p);
            long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=900001 AND permission_id=?",Long.class,p);
            jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",rp);
        }
        var rules=new ArrayList<PolicyModel.Policy>();
        for(var op:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-totp"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())if(op.action().startsWith("system:"))rules.add(new PolicyModel.Policy("owned-"+op.action().replace(':','-'),new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11"),op.action(),("native-identity"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);policies.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,rules,List.of()),"owned-totp");
        initialGlobalTotp();
        configureTotp(Duration.ofMinutes(5));
    }
    void configureTotp(Duration enrollmentLifetime){
        totp=new JdbcNativeTotpCommands(source,new DataSourceTransactionManager(source),policies,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),clock,ZoneOffset.UTC,Duration.ofMinutes(5),enrollmentLifetime,3,Duration.ofMinutes(1),Duration.ofMinutes(1),()->SECRET,new TotpService()::verify,
            records->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(failDecision.get())throw new IllegalStateException("decision-audit-down");},
            mutation->{audit();if(expireAtAudit)try{Thread.sleep(150);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}},
            mutation->{if(mutation.realmKey().equals("GLOBAL"))security.revokeAllUserTokens(mutation.target(),"OWNED_TOTP",mutation.actor());else security.revokeScopedTokens(mutation.target(),11L,"TENANT",11L,"OWNED_TOTP",mutation.actor());});
    }
    void initialGlobalTotp(){
        var original=VerifiedCredentialContext.current();var previous=original.originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_TOTP")).findFirst().orElseThrow();
        jdbc.update("DELETE FROM user_auth_credential WHERE id=?",previous.credentialId());
        jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,credential_generation) VALUES(7,'LOCAL','TOTP',?,'GLOBAL',2)",new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("secretKey",SECRET,"activated",true,"digits",6,"period",30)));
        global=jdbc.queryForObject("SELECT id FROM user_auth_credential WHERE user_id=7 AND realm_key='GLOBAL' AND authentication_type='TOTP'",Long.class);
        jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,'TENANT',11,'TENANT:11',TRUE)",global);
        var proof=new CredentialRealmProof(7,global,2,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_TOTP",previous.verifiedAt(),previous.verificationOrigin());
        var factors=new ArrayList<>(original.originalFactors());factors.removeIf(p->p.factorAuthority().equals("FACTOR_TOTP"));factors.add(proof);requestScope.close();requestScope=VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),original.authorityUntil(),factors,VerifiedCredentialContext.Kind.REQUEST));var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(authentication.getAuthorities(),factors)));
    }
    NativeTotpCommands.Setup setupCommand(){return new NativeTotpCommands.Setup(UUID.randomUUID(),"2",null,"0");}
    NativeTotpCommands.Activate activateCommand(NativeTotpCommands.SetupResult s,String code){return new NativeTotpCommands.Activate(UUID.randomUUID(),s.view().enrollment().enrollmentId(),s.view().enrollment().revision(),s.view().enrollment().baseCredentialGeneration(),code);}
    String actualCode()throws Exception{var g=new TimeBasedOneTimePasswordGenerator();int code=g.generateOneTimePassword(new SecretKeySpec(new Base32().decode(SECRET),g.getAlgorithm()),Instant.now());return String.format(java.util.Locale.ROOT,"%06d",code);}
    long strongVersion(String scope){return jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=7 AND scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?",Long.class,scope,scope.equals("GLOBAL")?0:11,scope.equals("GLOBAL")?0:11);}
    int exactCount(){return jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential WHERE user_id=7 AND realm_key='TENANT:11' AND authentication_type='TOTP'",Integer.class);}
    int enrollmentCount(){return jdbc.queryForObject("SELECT COUNT(*) FROM pbac_totp_enrollment WHERE subject_id=7",Integer.class);}
    String wrongCode()throws Exception{return actualCode().equals("000000")?"111111":"000000";}
    @Test void pendingEnrollmentRetainsAccountCredentialBase(){
        var read=totp.read();assertEquals("GLOBAL",read.credential().realmKey());assertEquals("2",read.credential().generation());assertEquals("ABSENT",read.enrollment().state());
        var setup=totp.setup(setupCommand());assertEquals("2",setup.view().enrollment().baseCredentialGeneration());assertEquals(Long.toString(global),setup.view().enrollment().baseCredentialId());assertEquals(0,exactCount());assertEquals("GLOBAL",totp.read().credential().realmKey());assertEquals(2,jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE id=?",Integer.class,global));assertTrue(setup.otpauthUri().startsWith("otpauth://"));
    }
    @Test void sameCommandReturnsSamePrivateUriAndDeadlineNeverExtends(){var cmd=setupCommand();var first=totp.setup(cmd);var second=totp.setup(cmd);assertEquals(first,second);assertEquals(1,enrollmentCount());assertEquals(1,receipts());assertThrows(IllegalStateException.class,()->totp.setup(new NativeTotpCommands.Setup(cmd.commandId(),"1",null,"0")));}
    @Test void wrongCodeAttemptsCommitAndThresholdLockCannotBeResetByRetry()throws Exception{
        var setup=totp.setup(setupCommand());for(int n=1;n<=3;n++){assertThrows(NativeTotpCommands.EnrollmentCodeRejected.class,()->totp.activate(activateCommand(setup,wrongCode())));assertEquals(n,jdbc.queryForObject("SELECT failed_attempts FROM pbac_totp_enrollment WHERE id=?",Integer.class,setup.view().enrollment().enrollmentId()));}
        assertNotNull(jdbc.queryForObject("SELECT locked_until FROM pbac_totp_enrollment WHERE id=?",LocalDateTime.class,setup.view().enrollment().enrollmentId()));assertThrows(NativeTotpCommands.EnrollmentCodeRejected.class,()->totp.activate(activateCommand(setup,actualCode())));assertEquals(0,exactCount());assertEquals(3,jdbc.queryForObject("SELECT failed_attempts FROM pbac_totp_enrollment WHERE id=?",Integer.class,setup.view().enrollment().enrollmentId()));
    }
    @Test void realCodeUpdatesAccountCredentialAndInvalidatesAllScopes()throws Exception{
        long originalGlobal=strongVersion("GLOBAL"),originalScoped=strongVersion("TENANT");var setup=totp.setup(setupCommand());String code=actualCode();assertTrue(new TotpService().verify(SECRET,code));
        totp.activate(activateCommand(setup,code));assertEquals(originalGlobal+1,strongVersion("GLOBAL"));assertEquals(originalScoped,strongVersion("TENANT"));assertEquals(0,exactCount());assertEquals(3,jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE id=?",Integer.class,global));assertEquals("ACTIVATED",jdbc.queryForObject("SELECT status FROM pbac_totp_enrollment WHERE id=?",String.class,setup.view().enrollment().enrollmentId()));assertThrows(VerifiedCredentialContext.Rejected.class,totp::read);
    }
    @Test void revokeGlobalNeedsExplicitConfirmationAndStronglyInvalidatesOriginal(){long originalGlobal=strongVersion("GLOBAL"),originalScoped=strongVersion("TENANT");
        assertThrows(IllegalArgumentException.class,()->totp.revoke(new NativeTotpCommands.Revoke(UUID.randomUUID(),Long.toString(global),"2",false)));assertEquals(2,jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE id=?",Integer.class,global));
        totp.revoke(new NativeTotpCommands.Revoke(UUID.randomUUID(),Long.toString(global),"2",true));assertEquals(originalGlobal+1,strongVersion("GLOBAL"));assertEquals(originalScoped,strongVersion("TENANT"));assertEquals(3,jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE id=?",Integer.class,global));assertEquals("false",jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.activated')) FROM user_auth_credential WHERE id=?",String.class,global));assertThrows(VerifiedCredentialContext.Rejected.class,totp::read);
    }
    @Test void setupMutationAuditFailureRollsBackPendingAndReceipt(){failMutation.set(true);assertThrows(IllegalStateException.class,()->totp.setup(setupCommand()));assertEquals(0,enrollmentCount());assertEquals(0,receipts());assertEquals(0,exactCount());}
    @Test void activationAuditFailureRollsBackActualMaterialAndStrongState()throws Exception{var s=totp.setup(setupCommand());failMutation.set(true);assertThrows(IllegalStateException.class,()->totp.activate(activateCommand(s,actualCode())));failMutation.set(false);assertEquals(0,exactCount());assertEquals("PENDING",totp.read().enrollment().state());assertEquals(1,receipts());}
    @Test void expiryBeforeCommitRollsBackPrivatePending(){configureTotp(Duration.ofMillis(100));expireAtAudit=true;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->totp.setup(setupCommand()));assertEquals(0,enrollmentCount());assertEquals(0,receipts());expireAtAudit=false;assertEquals("GLOBAL",totp.read().credential().realmKey());}
    @Test void originalStrongResetAndNativeSourceWithdrawalRefuseReplay(){var cmd=setupCommand();totp.setup(cmd);revoke("system:self:totp:setup");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->totp.setup(cmd));security.revokeScopedTokens(7L,11L,"TENANT",11L,"OWNED_REVOKED",7L);assertThrows(VerifiedCredentialContext.Rejected.class,totp::read);}
    static class MutableClock extends Clock{Duration offset=Duration.ZERO;void advance(Duration d){offset=offset.plus(d);}public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){if(!z.equals(ZoneOffset.UTC))throw new IllegalArgumentException();return this;}public Instant instant(){return Instant.now().plus(offset);}}
}
