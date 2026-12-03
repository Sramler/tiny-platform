package com.tiny.platform.numbering.server;

import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import com.tiny.platform.numbering.grpc.v1.*;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jwt.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real standalone SpringBoot composition, actual platform master, actual JWT and TCP native authorization. */
class StandaloneNumberingApplicationMySqlIT {
    private JdbcTemplate admin,jdbc;private String database,url,user,password;private RSAKey key;
    private static final String ISSUER="https://owned-numbering.example";
    private static final long ID=880001;
    private static Map<String,Object> originalFactor(String type,long credentialId,Instant verifiedAt) {
        var origin=new LinkedHashMap<String,Object>();origin.put("globalVersion","1");origin.put("globalNotBefore",Instant.EPOCH.toString());
        origin.put("scopeType","TENANT");origin.put("tenantId",Long.toString(ID));origin.put("scopeId",Long.toString(ID));origin.put("scopeVersion","1");origin.put("scopeNotBefore",Instant.EPOCH.toString());
        return Map.of("authority","FACTOR_"+type,"verifiedAt",verifiedAt.toString(),"credentialId",Long.toString(credentialId),
            "credentialGeneration","1","realmKey","GLOBAL","verificationOrigin",origin);
    }
    @BeforeEach void prepare()throws Exception {
        password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";user=env("DB_USER","root");
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,user,password));database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");url=base+database+options;
        var source=new DriverManagerDataSource(url,user,password);jdbc=new JdbcTemplate(source);key=new RSAKeyGenerator(2048).keyID("owned-startup-key").generate();
        Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.isRegularFile(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml")))root=root.getParent();if(root==null)throw new IllegalStateException("Actual platform migration master required");final Path resources=root.resolve("tiny-platform-boot/src/main/resources");
        final Path fixtureRoot=root;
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
        var testClasses=Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        try(var dependencyFixture=new NumberingReviewedDependencyFixture();
            var authorityResources=new java.net.URLClassLoader(resourceUrls.toArray(java.net.URL[]::new),getClass().getClassLoader()){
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
            var migration=new SpringLiquibase(){
                @Override protected void performUpdate(liquibase.Liquibase runner)throws liquibase.exception.LiquibaseException{
                    runner.setChangeExecListener(new liquibase.changelog.visitor.AbstractChangeExecListener(){
                        @Override public void ran(liquibase.changelog.ChangeSet change,liquibase.changelog.DatabaseChangeLog log,
                                liquibase.database.Database database,liquibase.changelog.ChangeSet.ExecType result){
                            if("462-resource-lineage-repair-receipt".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedLineageRepairInputs();
                            }
                            if("462-resource-presentation-lineage-repair".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedDependencyClosureInputs();
                                seedDependencyEndpointInputs();
                            }
                            if("464-platform-run-control-carriers".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedPresentationCatalogueInputs();
                            }
                            if("465-resource-presentation-catalogue".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedProfileDependencyInputs();
                            }
                            if("477-page-presentation".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedRoutedTabInputs();
                            }
                            if("485-operation-configuration-structure".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                seedEmptyPolicyRelease(source);
                            }
                            if("493-role-navigation-lineage-receipt".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seed(jdbc,fixtureRoot);
                            }
                            if("493-tenant-dictionary-presentation-lineage".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                assertEquals(1,jdbc.queryForObject("""
                                        SELECT COUNT(*) FROM role_navigation_lineage_receipt
                                        WHERE repair_id='tenant-dictionary-presentation-493' AND role_id=21
                                          AND prior_revision=15 AND result_revision=16
                                          AND JSON_LENGTH(JSON_EXTRACT(original_document,'$.selected'))=46
                                        """,Integer.class));
                                seedHistoricalNumberingPresentation();
                            }
                            if("497-retire-tenant-credential-operations".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedMembershipPrerequisites(jdbc,fixtureRoot);
                            }
                            if("498-membership-entry-dependency".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedMembershipCataloguePrerequisites(jdbc,fixtureRoot);
                            }
                            if("501-handler-reconciliation-state".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedViewportPrerequisites(jdbc,fixtureRoot);
                            }
                            if("502-existing-optional-gesture-dependencies".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedTenantDetailPrerequisites(jdbc,fixtureRoot);
                            }
                            if("503-tenant-detail-gestures".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedExecutionControlPrerequisites(jdbc,fixtureRoot);
                            }
                            if("505-api-dependency-semantics-migrate".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                try { dependencyFixture.prepare(jdbc,testClasses); }
                                catch(java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                            }
                            if("511-handler-result-disposition".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                try {
                                    dependencyFixture.prepareComposite(jdbc,testClasses);
                                    dependencyFixture.prepareDeploymentReviews(jdbc,testClasses);
                                }
                                catch(java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                            }
                            if("512-api-composite-execution-requirements".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedResultDiscardPrerequisites(jdbc,fixtureRoot);
                            }
                            if("513-scheduling-result-discard-configuration".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedDemoResultPrerequisites(jdbc,fixtureRoot);
                            }
                            if("517-native-demo-command-result-configuration".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedPolicyContainerPrerequisites(jdbc,fixtureRoot);
                            }
                            if("532-platform-governance-requester-retire-old-guard".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                NumberingHistorical493Fixture.seedDemoEditCandidatesPrerequisites(jdbc,fixtureRoot);
                            }
                            if("506-reviewed-api-dependency-semantics".equals(change.getId()) && result==liquibase.changelog.ChangeSet.ExecType.EXECUTED) {
                                assertEquals(dependencyFixture.reviewedRows(),jdbc.queryForObject("""
                                        SELECT COUNT(*) FROM api_dependency_semantics_receipt
                                        WHERE migration_id='506-reviewed-api-dependency-semantics'
                                        """,Integer.class));
                            }
                        }
                    });
                    super.performUpdate(runner);
                }
            };
            migration.setDataSource(source);migration.setResourceLoader(new DefaultResourceLoader(authorityResources));migration.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");migration.afterPropertiesSet();
        }
        jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status) VALUES(?,'pbac_grpc_owned','PBAC owned startup',TRUE,'ACTIVE')",ID);
        seedActor(ID);
        seedActor(ID+100);
        jdbc.update("INSERT INTO role(id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(?,'TENANT',?,'PBAC_GRPC_OWNED','PBAC owned',TRUE,FALSE,'NORMAL','NONE',NOW())",ID,ID);
        jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',?,?,?,'TENANT',?,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())",ID,ID,ID,ID);
        jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',?,?,?,'TENANT',?,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())",ID+100,ID,ID,ID);
        jdbc.update("INSERT INTO document_number_rule(id,tenant_id,rule_code,status,created_at,updated_at) VALUES(?,?,'OWNED-RULE','ENABLED',NOW(),NOW())",ID,Long.toString(ID));
        jdbc.update("INSERT INTO document_number_rule_version(id,tenant_id,rule_id,version_no,pattern,reset_cycle,timezone,status,created_at,updated_at) VALUES(?,?,?,1,'N-{seq:4}','DAY','UTC','PUBLISHED',NOW(),NOW())",ID,Long.toString(ID),ID);
        jdbc.update("UPDATE document_number_rule SET current_version_id=? WHERE id=?",ID,ID);
        var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
        var registry=OperationRegistry.configured(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration(source,manager));
        var policies=new JdbcPolicyReleaseStore(source,registry,Set.of(),manager);
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,Long.toString(ID));
        var grants=new LinkedHashMap<Long,PolicyModel.Policy>();
        long permission=ID;
        for(String point:List.of("numbering.flow.external.register","numbering.flow.external.list",
            "numbering.flow.relation.link","numbering.flow.relation.list","numbering.regulatory.post",
            "numbering.regulatory.list","numbering.regulatory.request","numbering.regulatory.approve",
            "numbering.regulatory.reject")) {
            var operation=registry.requireExecutionPoint(point);
            jdbc.update("""
                INSERT INTO permission(id,permission_code,permission_name,module_code,action_code,permission_type,enabled,tenant_id,built_in_flag,created_at,updated_at)
                VALUES(?,?,?,'numbering',?,'BUTTON',TRUE,?,FALSE,NOW(),NOW())
                """,permission,operation.action(),point,point,ID);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",ID,permission,ID);
            Long rolePermission=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,ID,permission++);
            jdbc.update("""
                INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision)
                VALUES(?,'{"kind":"constant","value":true}',1)
                """,rolePermission);
            grants.put(rolePermission,new PolicyModel.Policy("owned-"+point,scope,operation.action(),operation.resourceType(),
                PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.copyOf(grants.values()),List.of()),"owned-standalone-fixture");
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(tx ->
            grants.forEach((rolePermission,policy) ->
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activateInherited(
                    jdbc,registry,rolePermission,scope,policy.action(),policy.resourceType(),List.of(policy),UUID.randomUUID().toString(),
                    epoch+1,LocalDateTime.now(ZoneOffset.UTC))));
    }
    private void seedActor(long actor) {
        jdbc.update("INSERT INTO `user`(id,user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count,builtin) VALUES(?,?,?,TRUE,TRUE,TRUE,TRUE,0,FALSE)",actor,"owned_numbering_"+actor,"owned_numbering_"+actor);
        jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at) VALUES(?,?,'ACTIVE','2000-01-01')",ID,actor);
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(?,'TENANT',?,'Owned native actor',1)",actor,ID);
        for(String factor:List.of("PASSWORD","TOTP")) {
            long credentialId=actor+("PASSWORD".equals(factor)?10:11);
            String configuration="TOTP".equals(factor)?"{\"activated\":true}":"{}";
            jdbc.update("INSERT INTO user_auth_credential(id,user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(?,?,'LOCAL',?,?,'GLOBAL',NULL,1)",credentialId,actor,factor,configuration);
            jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,'TENANT',?,?,TRUE)",credentialId,ID,"TENANT:"+ID);
        }
        jdbc.update("INSERT INTO user_token_security_state(user_id,scope_type,token_version,token_not_before) VALUES(?,'GLOBAL',1,'1970-01-01')",actor);
        jdbc.update("INSERT INTO user_token_security_state(user_id,tenant_id,scope_type,scope_id,token_version,token_not_before) VALUES(?,?,'TENANT',?,1,'1970-01-01')",actor,ID,ID);
    }
    private void seedLineageRepairInputs(){
        seedLineageMenu(1L,"TENANT","user","/system/user");
        seedLineageMenu(null,"PLATFORM","platform-dicts","/platform/dicts");
        seedLineageMenu(1L,"TENANT","dict","/system/dict");
        for(Long tenant:Arrays.asList(null,3L,5L,6L,7L)){
            jdbc.update("""
                    INSERT INTO permission(tenant_id,permission_code,permission_name,enabled)
                    SELECT ?,'access:user:list','Fixture user list',TRUE
                    WHERE NOT EXISTS (SELECT 1 FROM permission WHERE tenant_id <=> ? AND permission_code='access:user:list')
                    """,tenant,tenant);
        }
    }
    private void seedLineageMenu(Long tenant,String scope,String name,String path){
        jdbc.update("""
                INSERT INTO menu(tenant_id,resource_level,name,title,path,type,enabled)
                SELECT ?,?,?,?, ?,1,TRUE WHERE NOT EXISTS (
                    SELECT 1 FROM menu WHERE tenant_id <=> ? AND resource_level=? AND path=? AND enabled
                )
                """,tenant,scope,name,name,path,tenant,scope,path);
    }
    private void seedDependencyClosureInputs(){
        for(String path:List.of("/platform/token-debug","/system/tenant","/platform/process","/platform/scheduling","/export/task","/export/testData")) {
            seedLineageMenu(null,"PLATFORM",path.substring(path.lastIndexOf('/')+1),path);
        }
        for(String path:List.of("/process/modeling","/process/deployment","/process/definition","/process/instance","/process/task","/scheduling/chain/history","/export/task","/export/testData")) {
            seedLineageMenu(1L,"TENANT",path.substring(path.lastIndexOf('/')+1),path);
        }
        seedLineageMenu(3L,"TENANT","history","/scheduling/chain/history");
        for(String action:List.of("edit","delete","freeze","unfreeze","decommission")) {
            seedDependencyAction(null,"PLATFORM","/system/tenant","tenant-"+action+"-authority");
        }
        for(String entity:List.of("type","item")) {
            for(String action:List.of("create","delete")) {
                seedDependencyAction(null,"PLATFORM","/platform/dicts","dict-"+entity+"-"+action+"-authority");
            }
        }
        seedDependencyAction(1L,"TENANT","/system/user","view");
        for(long tenant:List.of(3L,5L,6L,7L)) {
            for(String action:List.of("create","edit")) {
                seedDependencyAction(tenant,"TENANT","/system/user",action);
            }
        }
    }
    private void seedDependencyAction(Long tenant,String scope,String path,String action){
        jdbc.update("""
                INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,presentation_kind,parent_menu_id,enabled)
                SELECT ?,?,?,?, ?,?,'UI_ACTION',
                    (SELECT id FROM menu WHERE tenant_id <=> ? AND resource_level=? AND path=? AND enabled),TRUE
                WHERE NOT EXISTS (SELECT 1 FROM ui_action WHERE tenant_id <=> ? AND resource_level=? AND page_path=? AND action_key=? AND enabled)
                """,tenant,scope,action,action,action,path,tenant,scope,path,tenant,scope,path,action);
    }
    private void seedDependencyEndpointInputs(){
        var userEndpoints=List.of(
                "GET /sys/org/list",
                "GET /sys/organization-affiliations/user/{userId}",
                "GET /sys/users",
                "GET /sys/users/{id}",
                "GET /sys/users/{userId}/profile",
                "POST /sys/user-provisions",
                "PUT /sys/users/{userId}/profile");
        for(long tenant:List.of(3L,5L,6L,7L)) {
            for(String endpoint:userEndpoints) seedDependencyEndpoint(tenant,endpoint);
        }
        for(String endpoint:List.of(
                "GET /scheduling/chain/runs",
                "GET /scheduling/chain/{chainId}/run/{runId}",
                "GET /scheduling/chain/{chainId}/run/{runId}/control",
                "GET /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}",
                "GET /scheduling/chain/{chainId}/run/{runId}/nodes",
                "GET /scheduling/chain/{chainId}/runs",
                "GET /sys/scheduling/chains",
                "GET /sys/scheduling/chains/{chainId}/versions/{versionId}",
                "POST /scheduling/chain/{chainId}/run/{runId}/control/pause",
                "POST /scheduling/chain/{chainId}/run/{runId}/control/resume",
                "POST /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}/pause",
                "POST /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}/resume",
                "POST /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}/retry",
                "POST /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}/trigger",
                "POST /scheduling/chain/{chainId}/run/{runId}/retry",
                "POST /scheduling/chain/{chainId}/run/{runId}/stop")) {
            seedDependencyEndpoint(3L,endpoint);
        }
    }
    private void seedDependencyEndpoint(long tenant,String endpoint){
        seedCatalogueEndpoint(tenant,"TENANT",endpoint);
    }
    private void seedCatalogueEndpoint(Long tenant,String scope,String endpoint){
        String[] parts=endpoint.split(" ",2);
        jdbc.update("""
                INSERT INTO api_endpoint(tenant_id,resource_level,name,title,method,uri,enabled)
                SELECT ?,?,CONCAT('fixture-api-',LEFT(SHA2(?,256),32)),?,?,?,TRUE
                WHERE NOT EXISTS (
                    SELECT 1 FROM api_endpoint WHERE tenant_id <=> ? AND resource_level=? AND method=? AND uri=?
                )
                """,tenant,scope,endpoint,endpoint,parts[0],parts[1],tenant,scope,parts[0],parts[1]);
    }
    private void seedPresentationCatalogueInputs(){
        seedCataloguePermissions("TENANT","/scheduling/chain",List.of("scheduling:chain:execute"));
        seedCataloguePermissions("TENANT","/scheduling/task",List.of("scheduling:task:execute"));
        seedCataloguePermissions("TENANT","/scheduling/chain/history",List.of("scheduling:chain:retry", "scheduling:chain:stop", "scheduling:instance:list", "scheduling:instance:read", "scheduling:node:pause", "scheduling:node:resume", "scheduling:node:retry", "scheduling:node:trigger", "scheduling:run-control:pause", "scheduling:run-control:read", "scheduling:run-control:resume", "scheduling:run:read"));
        seedCataloguePermissions("PLATFORM","/export/testData",List.of("platform:demo:usage:read"));
        seedCataloguePermissions("TENANT","/export/testData",List.of("tenant:demo:usage:read"));
        seedCataloguePermissions("PLATFORM","/platform/scheduling",List.of("platform:scheduling:chain:execute", "platform:scheduling:chain:retry", "platform:scheduling:chain:stop", "platform:scheduling:node:pause", "platform:scheduling:node:resume", "platform:scheduling:node:retry", "platform:scheduling:node:trigger", "platform:scheduling:task:execute"));
        for(var owner:jdbc.queryForList("SELECT DISTINCT tenant_id FROM menu WHERE resource_level=? AND path=? AND type=1 AND enabled", "TENANT","/scheduling/chain/history")) {
            seedCatalogueEndpoint((Long)owner.get("tenant_id"),"TENANT","GET /scheduling/execution-log/{instanceId}");
        }
        for(var owner:jdbc.queryForList("SELECT DISTINCT tenant_id FROM menu WHERE resource_level=? AND path=? AND type=1 AND enabled", "PLATFORM","/platform/scheduling")) {
            seedCatalogueEndpoint((Long)owner.get("tenant_id"),"PLATFORM","POST /scheduling/task/{id}/trigger");
        }
    }
    private void seedCataloguePermissions(String scope,String path,List<String> actions){
        for(String action:actions) {
            jdbc.update("""
                    INSERT INTO permission(tenant_id,permission_code,permission_name,enabled)
                    SELECT DISTINCT m.tenant_id,?,?,TRUE FROM menu m
                    WHERE m.resource_level=? AND m.path=? AND m.type=1 AND m.enabled
                        AND NOT EXISTS (
                            SELECT 1 FROM permission p WHERE p.tenant_id <=> m.tenant_id AND p.permission_code=?
                        )
                    """,action,action,scope,path,action);
        }
    }
    private void seedProfileDependencyInputs(){
        for(long tenant:List.of(3L,5L,6L,7L)) {
            seedLineageMenu(tenant,"TENANT","setting","/profile/setting");
            seedLineageMenu(tenant,"TENANT","center","/profile/center");
            jdbc.update("UPDATE menu SET dependency_declared=1,dependency_revision=1 WHERE tenant_id=? AND resource_level='TENANT' AND path IN ('/profile/setting','/profile/center') AND dependency_revision=0",tenant);
            seedProfileDependency(tenant,"/profile/setting","self-profile-save","PUT /self/identity/profile");
            seedProfileDependency(tenant,"/profile/setting","self-password-change","POST /self/identity/password");
            seedProfileDependency(tenant,"/profile/setting","self-totp-revoke","POST /self/identity/totp/revoke");
            seedProfileDependency(tenant,"/profile/setting","self-avatar-write","POST /sys/users/current/avatar/prepare");
            seedProfileDependency(tenant,"/profile/setting","self-avatar-write","POST /sys/users/current/avatar");
            seedProfileDependency(tenant,"/profile/setting","self-avatar-delete","POST /sys/users/current/avatar/delete-prepare");
            seedProfileDependency(tenant,"/profile/setting","self-avatar-delete","DELETE /sys/users/current/avatar");
            seedProfileDependency(tenant,"/profile/center","profile-login-history","GET /sys/users/current/login-history");
        }
    }
    private void seedProfileDependency(long tenant,String path,String action,String endpoint){
        seedDependencyAction(tenant,"TENANT",path,action);
        seedDependencyEndpoint(tenant,endpoint);
        String[] parts=endpoint.split(" ",2);
        jdbc.update("""
                INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id)
                SELECT u.id,a.id FROM ui_action u JOIN api_endpoint a ON a.tenant_id=u.tenant_id AND a.resource_level=u.resource_level
                WHERE u.tenant_id=? AND u.resource_level='TENANT' AND u.page_path=? AND u.action_key=? AND u.enabled
                  AND a.method=? AND a.uri=? AND a.enabled
                  AND NOT EXISTS (
                      SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=u.id AND d.api_endpoint_id=a.id
                  )
                """,tenant,path,action,parts[0],parts[1]);
    }
    private void seedRoutedTabInputs(){
        seedRoutedTab(5752,null,"PLATFORM","/platform/users","list");
        seedRoutedTab(5760,null,"PLATFORM","/platform/users","tenant-list");
        var actions=List.of("resource-tree","resource-menu","resource-ui-actions","resource-api-endpoints");
        for(int index=0;index<actions.size();index++) {
            seedRoutedTab(9419+index,null,"PLATFORM","/system/resource",actions.get(index));
            seedRoutedTab(9423+index,1L,"TENANT","/system/resource",actions.get(index));
        }
    }
    private void seedRoutedTab(long id,Long tenant,String scope,String path,String action){
        int inserted=jdbc.update("""
                INSERT INTO ui_action(id,tenant_id,resource_level,name,title,action_key,page_path,presentation_kind,parent_menu_id,enabled)
                SELECT ?,m.tenant_id,m.resource_level,?,?,?,m.path,'TAB',m.id,TRUE FROM menu m
                WHERE m.tenant_id <=> ? AND m.resource_level=? AND m.path=? AND m.enabled
                """,id,"fixture-route-"+id,action,action,tenant,scope,path);
        assertEquals(1,inserted,"Historical tab owner required for fixture "+id);
        jdbc.update("""
                UPDATE ui_action child JOIN ui_action tab ON tab.id=child.parent_ui_action_id
                SET child.parent_ui_action_id=?
                WHERE tab.id<>? AND tab.tenant_id <=> ? AND tab.resource_level=? AND tab.page_path=?
                  AND tab.action_key=? AND tab.presentation_kind='TAB'
                """,id,id,tenant,scope,path,action);
    }
    private void seedEmptyPolicyRelease(javax.sql.DataSource source){
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);
        if(epoch==0 && jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release",Integer.class)==0) {
            var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
            new JdbcPolicyReleaseStore(source,registry,Set.of()).bootstrapIsolatedValidation(0,
                new PolicyRelease(1,List.of(),List.of()),"owned-numbering-empty-policy");
        }
    }
    private void seedHistoricalNumberingPresentation(){
        var predecessorActions=jdbc.queryForList("""
                SELECT id FROM ui_action WHERE tenant_id=1 AND resource_level='TENANT'
                  AND name='numbering-template-derive' AND action_key='numbering-template-derive'
                  AND page_path='/system/numbering'
                """,Long.class);
        for(long action:predecessorActions) {
            String fixtureKey="fixture-238-template-derive-"+action;
            assertEquals(1,jdbc.update("UPDATE ui_action SET name=?,action_key=? WHERE id=?",fixtureKey,fixtureKey,action));
        }
        jdbc.update("""
                INSERT INTO menu(id,tenant_id,resource_level,name,title,path,type,enabled)
                SELECT 4366,1,'TENANT','fixture-numbering','Numbering fixture','/system/numbering',1,TRUE
                WHERE NOT EXISTS (SELECT 1 FROM menu WHERE id=4366)
                """);
        for(String action:List.of("retire","delete","publish","preview","update")) {
            String key="numbering-rule-"+action;
            jdbc.update("""
                    INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,presentation_kind,parent_menu_id,enabled)
                    SELECT 1,'TENANT',?,? ,?,'/system/numbering','UI_ACTION',4366,TRUE
                    WHERE NOT EXISTS (SELECT 1 FROM ui_action WHERE parent_menu_id=4366 AND action_key=?)
                    ""","fixture-494-"+key,key,key,key);
        }
        seedHistoricalNumberingEndpoint(19739,"GET","/sys/numbering/rules/{ruleCode}/versions");
        seedHistoricalNumberingEndpoint(19933,"POST","/sys/numbering/governance/derive-missing");
        seedCataloguePermissions("TENANT","/system/numbering",List.of("numbering:governance:template:derive"));
    }
    private void seedHistoricalNumberingEndpoint(long id,String method,String path){
        jdbc.update("""
                INSERT INTO api_endpoint(id,tenant_id,resource_level,name,title,method,uri,enabled)
                SELECT ?,1,'TENANT',?,'Numbering fixture',?,?,TRUE
                WHERE NOT EXISTS (SELECT 1 FROM api_endpoint WHERE id=?)
                """,id,"fixture-numbering-"+id,method,path,id);
    }
    @AfterEach void cleanup(){if(database!=null&&database.matches("tp_pbac_[a-f0-9]{32}"))admin.execute("DROP DATABASE `"+database+"`");}
    @Test void actualStandaloneApplicationStartsWithNativeCompositionAndExecutesSignedTcpCall()throws Exception {
        try(var context=new SpringApplicationBuilder(TinyNumberingServerApplication.class,OwnedJwtDecoder.class).initializers(application->application.getBeanFactory().registerSingleton("ownedJwtKey",key)).properties(
                "spring.config.name=owned-numbering-it","spring.datasource.url="+url,"spring.datasource.username="+user,"spring.datasource.password="+password,
                "spring.jpa.hibernate.ddl-auto=none","spring.jpa.open-in-view=false","spring.liquibase.enabled=false","spring.grpc.server.port=0","spring.grpc.server.ssl.enabled=false",
                "server.port=0","tiny.numbering.grpc.enabled=true","tiny.numbering.grpc.issuer="+ISSUER,"tiny.numbering.authority-schema.owner=tiny-platform",
                "tiny.pbac.stored-time-zone=UTC","security.authentication.freshness.sensitive-totp=5m","spring.main.banner-mode=off","logging.level.root=WARN").run()){
            assertNotNull(context.getBean(com.tiny.platform.numbering.api.AuthorizedNumberingFacade.class));assertNotNull(context.getBean(com.tiny.platform.numbering.api.AuthorizedNumberingBusinessFlowFacade.class));assertNotNull(context.getBean(com.tiny.platform.numbering.api.AuthorizedRegulatoryNumberingFacade.class));
            int port=context.getBean(org.springframework.grpc.server.lifecycle.GrpcServerLifecycle.class).getPort();assertTrue(port>0);
            var channel=ManagedChannelBuilder.forAddress("127.0.0.1",port).usePlaintext().build();
            try {
                var stub=signedStub(channel,ID);
                var request=RegisterExternalNumberRequest.newBuilder().setAggregateType("invoice").setAggregateId("owned-1").setExternalSystem("owned-system").setExternalType("bill").setExternalNumber("OWNED-STANDALONE").setRequestId("owned-standalone-1").build();
                var registered=stub.registerExternalNumber(request);
                assertEquals("OWNED-STANDALONE",registered.getExternalNumber());
                var aggregate=AggregateReferenceRequest.newBuilder().setAggregateType("invoice").setAggregateId("owned-1").build();
                assertEquals(List.of(registered),stub.listExternalNumbers(aggregate).getItemsList());
                var linked=stub.linkBusinessNumber(LinkBusinessNumberRequest.newBuilder()
                    .setRelationType("PUSH").setSourceType("invoice").setSourceId("owned-1")
                    .setTargetType("order").setTargetId("owned-order").setRequestId("owned-link-1").build());
                assertEquals(List.of(linked),stub.listBusinessRelations(aggregate).getItemsList());
                assertEquals(ID,jdbc.queryForObject("SELECT created_by_user_id FROM numbering_external_identifier WHERE tenant_id=?",Long.class,Long.toString(ID)));
                var entry=stub.postRegulatoryNumber(PostRegulatoryNumberRequest.newBuilder()
                    .setRuleCode("OWNED-RULE").setRequestId("owned-post").setLedgerBook("BOOK").setFiscalPeriod("2026")
                    .setBusinessType("invoice").setBusinessId("owned-invoice").build());
                var ledger=ListRegulatoryEntriesRequest.newBuilder().setLedgerBook("BOOK").setFiscalPeriod("2026").setLimit(10).build();
                assertEquals(List.of(entry),stub.listRegulatoryEntries(ledger).getItemsList());
                var reviewer = signedStub(channel, ID + 100);
                var rejectable = stub.requestRegulatoryAction(RequestRegulatoryActionRequest.newBuilder()
                    .setLedgerEntryId(entry.getId()).setActionType("VOID")
                    .setReason("Isolated rejection acceptance").setRequestId("owned-rejectable").build());
                assertEquals("PENDING", rejectable.getStatus());
                var rejection = RejectRegulatoryActionRequest.newBuilder()
                    .setGovernanceRequestId(rejectable.getId()).setReason("Keep the posted entry")
                    .setRequestId("owned-reject").build();
                assertEquals(Status.Code.PERMISSION_DENIED,
                    assertThrows(StatusRuntimeException.class, () -> stub.rejectRegulatoryAction(rejection)).getStatus().getCode());
                assertEquals("PENDING", jdbc.queryForObject(
                    "SELECT status FROM numbering_regulatory_governance WHERE id=?", String.class, rejectable.getId()));
                assertEquals("REJECTED", reviewer.rejectRegulatoryAction(rejection).getStatus());
                assertEquals(ID + 100, jdbc.queryForObject(
                    "SELECT approved_by_user_id FROM numbering_regulatory_governance WHERE id=?", Long.class, rejectable.getId()));
                assertEquals(List.of(entry), stub.listRegulatoryEntries(ledger).getItemsList());
                var pending=stub.requestRegulatoryAction(RequestRegulatoryActionRequest.newBuilder()
                    .setLedgerEntryId(entry.getId()).setActionType("VOID").setReason("Isolated acceptance").setRequestId("owned-void").build());
                assertEquals("PENDING",pending.getStatus());
                var approval=ApproveRegulatoryActionRequest.newBuilder()
                    .setGovernanceRequestId(pending.getId()).setRequestId("owned-approve").build();
                assertEquals(Status.Code.PERMISSION_DENIED,
                    assertThrows(StatusRuntimeException.class,()->stub.approveRegulatoryAction(approval)).getStatus().getCode());
                assertEquals("APPROVED",reviewer.approveRegulatoryAction(approval).getStatus());
                var result=stub.listRegulatoryEntries(ledger).getItemsList().getFirst();
                assertEquals(entry.getId(),result.getId());
                assertEquals("VOIDED",result.getStatus());
                assertEquals(ID+100,jdbc.queryForObject("SELECT approved_by_user_id FROM numbering_regulatory_governance WHERE id=?",Long.class,pending.getId()));
                jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=? AND scope_type='GLOBAL'",ID);
                assertEquals(Status.Code.UNAUTHENTICATED,assertThrows(StatusRuntimeException.class,()->stub.registerExternalNumber(request)).getStatus().getCode());
            }finally{channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);}
        }
    }
    private NumberingServiceGrpc.NumberingServiceBlockingStub signedStub(ManagedChannel channel,long actor) {
        Instant now=Instant.now();var epoch=LocalDateTime.of(1970,1,1,0,0);var strong=TokenSecurityStates.effective(actor,ID,"TENANT",ID,1,1,epoch,epoch);
        var claims=JwtClaimsSet.builder().issuer(ISSUER).subject(Long.toString(actor)).issuedAt(now).expiresAt(now.plusSeconds(300)).claim("userId",actor).claim("activeTenantId",ID).claim("activeScopeType","TENANT").claim("activeScopeId",ID).claim("tokenSecurityVersion",strong.tokenSecurityVersion()).claim("tokenNotBefore",strong.tokenNotBefore().toInstant(java.time.ZoneOffset.UTC).toString()).claim("verified_factors",List.of(originalFactor("PASSWORD",actor+10,now),originalFactor("TOTP",actor+11,now))).build();
        var encoder=new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));String token=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256).build(),claims)).getTokenValue();
        var headers=new Metadata();headers.put(Metadata.Key.of("authorization",Metadata.ASCII_STRING_MARSHALLER),"Bearer "+token);return NumberingServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10,TimeUnit.SECONDS).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }
    @TestConfiguration(proxyBeanMethods=false) public static class OwnedJwtDecoder {
        @Bean public JwtDecoder jwtDecoder(RSAKey key)throws Exception {var decoder=NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));return decoder;}
    }
    private static String env(String name,String fallback){String value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
}
