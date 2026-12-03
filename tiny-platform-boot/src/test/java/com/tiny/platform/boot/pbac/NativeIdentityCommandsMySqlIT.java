package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcNativeIdentityCommands;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

/** Real full master, original issuer, native sources, realm materials and same-transaction audit/invalidation. */
class NativeIdentityCommandsMySqlIT {
    JdbcTemplate admin,jdbc;String database;DriverManagerDataSource source;
    final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4);
    Clock clock=Clock.systemUTC();JdbcPolicyReleaseStore policies;JdbcNativeIdentityCommands commands;
    VerifiedCredentialContext.Scope requestScope;TokenSecurityStateService security;
    List<List<PbacExecutionService.AuditRecord>> decisions=new ArrayList<>();
    AtomicBoolean failDecision=new AtomicBoolean(),failMutation=new AtomicBoolean();
    static final NativeIdentityCommands.Profile INITIAL=new NativeIdentityCommands.Profile("Original tenant label","old@example.com","111");
    static final NativeIdentityCommands.Profile NEXT=new NativeIdentityCommands.Profile("Next tenant label","next@example.com","222");
    @BeforeEach void prepare()throws Exception{
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required for real owned MySQL test");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user=env("DB_USER","root");admin=new JdbcTemplate(new DriverManagerDataSource(base+options,user,password));database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,user,password);jdbc=new JdbcTemplate(source);installMaster();
        // A missing 408 master include is a failure, never a hand-built schema or skipped test.
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_identity_command_receipt'",Integer.class));
        jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(11,'pbac_identity_owned','Owned identity',TRUE,'ACTIVE',5)");
        user(7,"owned_actor");user(8,"owned_target");
        for(long id:List.of(7L,8L)){
            jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(11,?,'ACTIVE','2000-01-01',FALSE)",id);
            jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,email,phone,revision) VALUES(?,'TENANT',11,?,?,?,1)",id,INITIAL.displayName(),INITIAL.email(),INITIAL.phone());
        }
        jdbc.update("INSERT INTO platform_user_profile(user_id,status,display_name) VALUES(7,'ACTIVE','Owned platform actor')");
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,display_name,revision) VALUES(7,'PLATFORM','Owned platform actor',1)");
        for(boolean platform:List.of(false,true)){
            long role=platform?900002:900001;
            jdbc.update("INSERT INTO role(id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(?,?,?,?,?,TRUE,FALSE,'NORMAL','NONE',NOW())",role,platform?"PLATFORM":"TENANT",platform?null:11L,platform?"PBAC_IDENTITY_PLATFORM":"PBAC_IDENTITY_TENANT","Owned identity role");
            jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,?,?,?,?,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())",role,platform?null:11L,platform?"PLATFORM":"TENANT",platform?null:11L);
            for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())if(operation.action().startsWith(platform?"platform:":"system:")){
                long permission=900100+new ArrayList<>(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()).indexOf(operation);
                var defined=jdbc.queryForList("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=?",Long.class,operation.action(),platform?0:11);
                if(defined.isEmpty())jdbc.update("INSERT INTO permission(id,permission_code,permission_name,module_code,action_code,permission_type,enabled,tenant_id,built_in_flag,created_at,updated_at) VALUES(?,?,'Owned native identity','native-identity',?,'BUTTON',TRUE,?,FALSE,NOW(),NOW())",permission,operation.action(),"owned-"+permission,platform?null:11L);
                else {if(defined.size()!=1)throw new IllegalStateException("Exact operation declaration required");permission=defined.getFirst();}
                jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",role,permission,platform?null:11L);
                long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,role,permission);
                jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",rp);
            }
        }
        policies=new JdbcPolicyReleaseStore(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),Set.of());publish(Map.of());
        security=new TokenSecurityStateService(new NamedParameterJdbcTemplate(source));
        commands=new JdbcNativeIdentityCommands(source,new DataSourceTransactionManager(source),policies,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),clock,ZoneOffset.UTC,Duration.ofMinutes(5),
            encoder::encode,encoder::matches,
            records->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(failDecision.get())throw new IllegalStateException("decision-audit-down");decisions.add(records);},
            mutation->{audit();},mutation->{audit();},mutation->{audit();},mutation->{audit();},
            mutation->{if("GLOBAL".equals(mutation.realmKey()))security.revokeAllUserTokens(mutation.target(),"OWNED_PASSWORD",mutation.actor());else{Long tenant=mutation.realmKey().startsWith("TENANT:")?Long.valueOf(mutation.realmKey().substring(7)):null;security.revokeScopedTokens(mutation.target(),tenant,tenant==null?"PLATFORM":"TENANT",tenant,"OWNED_PASSWORD",mutation.actor());}},
            (target,actor)->security.revokeAllUserTokens(target,"OWNED_GLOBAL_IDENTITY",actor));
        original(11L);
    }
    void audit(){assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(failMutation.get())throw new IllegalStateException("mutation-audit-down");}
    void original(Long tenant){if(requestScope!=null)requestScope.close();TenantContext.clear();TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);TenantContext.setActiveScopeType(tenant==null?"PLATFORM":"TENANT");
        Instant now=clock.instant();var stamp=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7,tenant,clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),now.plusSeconds(300));requestScope=VerifiedCredentialContext.bind(stamp);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,tenant,"owned_actor","",List.of(),true,true,true,true),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),stamp.originalFactors())));
    }
    void user(long id,String name){jdbc.update("INSERT INTO `user`(id,username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) VALUES(?,?,?,TRUE,TRUE,TRUE,TRUE,0)",id,name,name);}
    void publish(Map<String,PolicyModel.Condition> overrides){var rules=new ArrayList<PolicyModel.Policy>();for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
        boolean platform=operation.action().startsWith("platform:");rules.add(new PolicyModel.Policy("owned-"+operation.action().replace(':','-'),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11"),operation.action(),("native-identity"),PolicyModel.Effect.ALLOW,overrides.getOrDefault(operation.action(),new PolicyModel.Constant(true)),Set.of()));}
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);policies.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,rules,List.of()),"owned-native-identity");}
    @AfterEach void cleanup(){if(requestScope!=null)requestScope.close();VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();if(database!=null&&database.matches("tp_pbac_[a-f0-9]{32}"))admin.execute("DROP DATABASE `"+database+"`");}
    @Test void profileCurrentProposedActualDecisionsCasReplayAndSourceRevocation(){
        var id=UUID.randomUUID();var command=new NativeIdentityCommands.ProfileUpdate(id,8,"1",NEXT);
        assertEquals(INITIAL,commands.readTenantProfile(8).profile());decisions.clear();
        revoke(com.tiny.platform.testsupport.OperationConfigurationFixture.load().requireExecutionPoints(Set.of("identity.tenant.profile.read")).action());
        assertThrows(AccessDeniedException.class,()->commands.readTenantProfile(8));
        assertEquals(INITIAL,commands.readTenantProfileForEdit(8).profile());decisions.clear();
        var after=commands.updateTenantProfile(command);assertEquals("2",after.revision());assertEquals(NEXT,after.profile());
        assertEquals(2,decisions.getFirst().size());assertEquals(after,commands.readTenantProfileForEdit(8));assertEquals(after,commands.updateTenantProfile(command));
        assertThrows(IllegalStateException.class,()->commands.updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(UUID.randomUUID(),8,"1",INITIAL)));
        revoke(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.tenant.profile.update")).action()));
        assertThrows(AccessDeniedException.class,()->commands.readTenantProfileForEdit(8));
        assertThrows(AccessDeniedException.class,()->commands.updateTenantProfile(command));assertEquals("2",profileRevision(8));
    }
    @Test void profileProposedPolicyDenialNeverWrites(){
        publish(Map.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.tenant.profile.update")).action()),new PolicyModel.Constant(false)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->commands.updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(UUID.randomUUID(),8,"1",NEXT)));
        assertEquals(INITIAL,commands.readTenantProfile(8).profile());assertEquals(0,receipts());
    }
    @Test void profileActualAfterPolicyDenialRollsBackPhysicalMutation(){
        publish(Map.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.tenant.profile.update")).action()),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256")),new PolicyModel.Text(digest(NEXT.displayName(),NEXT.email(),NEXT.phone())))));
        jdbc.execute("CREATE TRIGGER owned_profile_actual BEFORE UPDATE ON user_scope_profile FOR EACH ROW SET NEW.display_name=CONCAT(NEW.display_name,' drift')");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->commands.updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(UUID.randomUUID(),8,"1",NEXT)));
        assertEquals(INITIAL,commands.readTenantProfile(8).profile());assertEquals("1",profileRevision(8));assertEquals(0,receipts());
    }
    @Test void selfDisabledExactMaterialShadowsActiveGlobalAndRejectsChange(){
        var proof=passwordProof();jdbc.update("UPDATE user_auth_credential SET authentication_configuration=? WHERE id=?",new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("password",encoder.encode("original-password"))),proof.credentialId());
        material(7,"GLOBAL",null,"global-old-password",null,true);
        jdbc.update("UPDATE user_auth_scope_policy SET is_method_enabled=FALSE WHERE credential_id=? AND scope_key='TENANT:11'",proof.credentialId());
        assertThrows(VerifiedCredentialContext.Rejected.class,()->commands.readOwnPassword());
        assertThrows(VerifiedCredentialContext.Rejected.class,()->commands.changeOwnPassword(ownChange(proof,"original-password",false)));
        assertTrue(encoder.matches("original-password",encoded(proof.credentialId())));
    }
    @Test void selfOriginalCredentialGenerationChangeCannotBeRepairedByCurrentMaterial(){
        var proof=passwordProof();jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation+1,authentication_configuration=? WHERE id=?",new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("password",encoder.encode("original-password"))),proof.credentialId());
        assertThrows(VerifiedCredentialContext.Rejected.class,()->commands.changeOwnPassword(ownChange(proof,"original-password",false)));assertEquals(0,receipts());
    }
    @Test void selfGlobalRequiresExplicitConfirmationAndSuccessStronglyInvalidatesOriginalRequest(){
        var proof=originalGlobalPassword();
        assertThrows(IllegalArgumentException.class,()->commands.changeOwnPassword(ownChange(proof,"original-password",false)));
        String oldVersion=VerifiedCredentialContext.current().tokenSecurityVersion();
        commands.changeOwnPassword(ownChange(proof,"original-password",true));
        assertEquals(2,jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE id=?",Integer.class,proof.credentialId()));
        assertNotEquals(oldVersion,security.resolveEffectiveState(7L,11L,"TENANT",11L).tokenSecurityVersion());
        assertThrows(VerifiedCredentialContext.Rejected.class,()->commands.readOwnProfile());
    }
    @Test void selfExactPasswordRequiresOriginalPasswordAndOnlyInvalidatesItsRealm(){
        var proof=passwordProof();jdbc.update("UPDATE user_auth_credential SET authentication_configuration=? WHERE id=?",new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("password",encoder.encode("original-password"))),proof.credentialId());
        assertThrows(AccessDeniedException.class,()->commands.changeOwnPassword(ownChange(proof,"wrong-password",false)));assertEquals(0,receipts());
        long globalBefore=jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=7 AND scope_type='GLOBAL'",Long.class);
        long scopeBefore=jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=7 AND scope_type='TENANT' AND tenant_id=11",Long.class);
        commands.changeOwnPassword(ownChange(proof,"original-password",false));
        assertEquals(globalBefore,jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=7 AND scope_type='GLOBAL'",Long.class));
        assertEquals(scopeBefore+1,jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=7 AND scope_type='TENANT' AND tenant_id=11",Long.class));
        assertThrows(VerifiedCredentialContext.Rejected.class,()->commands.readOwnProfile());
    }
    @Test void tenantProvisionHasFiniteQuotaNoRolesAndNoSameUsernameAdoption(){
        var command=provision("new_owned");var view=commands.provisionTenantIdentity(command);long target=Long.parseLong(view.userId());assertEquals("1",view.revision());assertEquals(view,commands.provisionTenantIdentity(command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_type='USER' AND principal_id=?",Integer.class,target));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user_role'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential WHERE user_id=? AND realm_key='TENANT:11'",Integer.class,target));
        assertThrows(IllegalStateException.class,()->commands.provisionTenantIdentity(provision("new_owned")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE username='new_owned'",Integer.class));
        jdbc.update("UPDATE tenant SET max_users=3 WHERE id=11");assertThrows(AccessDeniedException.class,()->commands.provisionTenantIdentity(provision("quota_owned")));
        jdbc.update("UPDATE tenant SET max_users=NULL WHERE id=11");assertThrows(AccessDeniedException.class,()->commands.provisionTenantIdentity(provision("missing_quota_owned")));
    }
    @Test void globalCreationOnlyCreatesSharedDefinitionAndIndependentReplay(){
        // Match upgraded production schemas: this required column need not have a default.
        jdbc.execute("ALTER TABLE `user` ALTER COLUMN failed_login_count DROP DEFAULT");
        assertEquals("NO",jdbc.queryForObject("SELECT IS_NULLABLE FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='failed_login_count'",String.class));
        assertNull(jdbc.queryForObject("SELECT COLUMN_DEFAULT FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='failed_login_count'",String.class));
        original(null);var command=UUID.randomUUID();var definition=new NativeIdentityCommands.Definition("global_owned","global_owned",true,true,true,true);
        var result=commands.createGlobalIdentity(command,definition);long target=Long.parseLong(result.userId());assertEquals(result,commands.createGlobalIdentity(command,definition));
        assertEquals(0,jdbc.queryForObject("SELECT failed_login_count FROM `user` WHERE id=?",Integer.class,target));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_profile WHERE user_id=?",Integer.class,target));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE user_id=?",Integer.class,target));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential WHERE user_id=?",Integer.class,target));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_type='USER' AND principal_id=?",Integer.class,target));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_user_profile WHERE user_id=?",Integer.class,target));
        assertThrows(IllegalStateException.class,()->commands.createGlobalIdentity(UUID.randomUUID(),definition));
    }
    @Test void mandatoryDecisionAuditFailureRollsBackProfileAndReceipt(){
        failDecision.set(true);assertThrows(IllegalStateException.class,()->commands.updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(UUID.randomUUID(),8,"1",NEXT)));
        assertEquals("1",profileRevision(8));assertEquals(INITIAL.displayName(),jdbc.queryForObject("SELECT display_name FROM user_scope_profile WHERE user_id=8 AND scope_key='TENANT:11'",String.class));assertEquals(0,receipts());
    }
    @Test void mandatoryMutationAuditFailureRollsBackProvisionDefinitionMaterialMemberAndReceipt(){
        failMutation.set(true);assertThrows(IllegalStateException.class,()->commands.provisionTenantIdentity(provision("audit_owned")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE username='audit_owned'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=11",Integer.class));assertEquals(0,receipts());
    }
    void revoke(String action){jdbc.update("DELETE g FROM pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=900001 AND p.permission_code=?",action);}
    int receipts(){return jdbc.queryForObject("SELECT COUNT(*) FROM pbac_identity_command_receipt WHERE subject_id=7",Integer.class);}
    String profileRevision(long user){return jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM user_scope_profile WHERE user_id=? AND scope_key='TENANT:11'",String.class,user);}
    String encoded(long credential){return jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.password')) FROM user_auth_credential WHERE id=?",String.class,credential);}
    com.tiny.platform.identityaccess.application.model.CredentialRealmProof passwordProof(){return VerifiedCredentialContext.current().originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_PASSWORD")).findFirst().orElseThrow();}
    NativeIdentityCommands.PasswordChange ownChange(com.tiny.platform.identityaccess.application.model.CredentialRealmProof proof,String old,boolean confirm){return new NativeIdentityCommands.PasswordChange(UUID.randomUUID(),Long.toString(proof.credentialId()),Long.toString(proof.credentialGeneration()),old,"replacement-password",confirm);}
    NativeIdentityCommands.Provision provision(String name){return new NativeIdentityCommands.Provision(UUID.randomUUID(),name,name,NEXT,"initial-owned-password");}
    long material(long user,String realm,Long tenant,String password,Instant expiry,boolean enabled){jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation,expires_at) VALUES(?,'LOCAL','PASSWORD',?,?,?,1,?)",user,new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("password",encoder.encode(password))),realm,tenant,expiry==null?null:LocalDateTime.ofInstant(expiry,ZoneOffset.UTC));long id=jdbc.queryForObject("SELECT id FROM user_auth_credential WHERE user_id=? AND realm_key=? AND authentication_type='PASSWORD'",Long.class,user,"TENANT".equals(realm)?"TENANT:"+tenant:realm);jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,'TENANT',11,'TENANT:11',?)",id,enabled);return id;}
    com.tiny.platform.identityaccess.application.model.CredentialRealmProof originalGlobalPassword(){
        // Explicit first issuer fixture, before any asynchronous or delegated execution; preserves original verification origin.
        var original=VerifiedCredentialContext.current();var previous=passwordProof();long global=material(7,"GLOBAL",null,"original-password",null,true);
        jdbc.update("DELETE FROM user_auth_credential WHERE id=?",previous.credentialId());
        var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7,global,1,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",previous.verifiedAt(),previous.verificationOrigin());
        var factors=new ArrayList<>(original.originalFactors());factors.removeIf(p->p.factorAuthority().equals("FACTOR_PASSWORD"));factors.add(proof);requestScope.close();requestScope=VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),original.authorityUntil(),factors,VerifiedCredentialContext.Kind.REQUEST));var authentication=SecurityContextHolder.getContext().getAuthentication();SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(authentication.getAuthorities(),factors)));return proof;
    }
    static String digest(String...values){try{var bytes=new java.io.ByteArrayOutputStream();var out=new java.io.DataOutputStream(bytes);for(String value:values){if(value==null){out.writeInt(-1);continue;}byte[] data=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);out.writeInt(data.length);out.write(data);}return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));}catch(Exception failure){throw new IllegalStateException(failure);}}
    static String env(String name,String fallback){String value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
    void installMaster()throws Exception{
        Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.isRegularFile(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml")))root=root.getParent();if(root==null)throw new IllegalStateException("Actual platform migration master required");final Path resources=root.resolve("tiny-platform-boot/src/main/resources");
        // Resolve the complete authoritative master from real source resources, including optional modules
        // which this deliberately minimal standalone application does not depend on at runtime.
        List<Path> resourceRoots=new ArrayList<>();resourceRoots.add(resources);
        try(var modules=Files.list(root)) {
            for(Path module:modules.filter(Files::isDirectory).filter(path->path.getFileName().toString().startsWith("tiny-")).sorted().toList()) {
                Path direct=module.resolve("src/main/resources");if(Files.isDirectory(direct)&&!direct.equals(resources))resourceRoots.add(direct);
                try(var children=Files.list(module)) {
                    for(Path child:children.filter(Files::isDirectory).filter(path->path.getFileName().toString().startsWith("tiny-")).sorted().toList()) {
                        Path nested=child.resolve("src/main/resources");if(Files.isDirectory(nested))resourceRoots.add(nested);
                    }
                }
            }
        }
        List<java.net.URL> resourceUrls=new ArrayList<>();for(Path resourceRoot:resourceRoots)resourceUrls.add(resourceRoot.toUri().toURL());
        // SpringResourceAccessor uses getResources as well as getResource. Platform-owned resources
        // take precedence; ambiguous resources from other modules remain visible and fail validation.
        try(var authorityResources=new java.net.URLClassLoader(resourceUrls.toArray(java.net.URL[]::new),getClass().getClassLoader()){
            private List<java.net.URL> actualResources(String name)throws java.io.IOException {
                String relative=name.startsWith("/")?name.substring(1):name;List<java.net.URL> found=new ArrayList<>();
                for(Path resourceRoot:resourceRoots) {
                    Path candidate=resourceRoot.resolve(relative).normalize();
                    if(!candidate.startsWith(resourceRoot))throw new java.io.IOException("Resource escapes its source root");
                    if(Files.exists(candidate)) {found.add(candidate.toUri().toURL());if(resourceRoot.equals(resources))break;}
                }
                return found;
            }
            @Override public java.net.URL getResource(String name){try{var found=actualResources(name);if(found.size()>1)throw new IllegalStateException("Ambiguous authoritative resource: "+name);return found.isEmpty()?super.getResource(name):found.getFirst();}catch(java.io.IOException invalid){throw new IllegalStateException(invalid);}}
            @Override public java.util.Enumeration<java.net.URL> getResources(String name)throws java.io.IOException {var found=actualResources(name);return found.isEmpty()?super.getResources(name):Collections.enumeration(found);}
        }){
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setResourceLoader(new DefaultResourceLoader(authorityResources));migration.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");migration.afterPropertiesSet();
        }
    }
}
