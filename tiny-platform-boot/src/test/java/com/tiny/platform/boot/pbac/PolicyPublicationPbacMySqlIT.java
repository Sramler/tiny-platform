package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.accesscontrol.spring.publication.JdbcPolicyPublicationService;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

/** Real current-source, proposal, release and transaction execution in an owned MySQL database. */
class PolicyPublicationPbacMySqlIT {
    private String database;
    private OwnedNativeIdentityCommandFixture fixture;
    private final ThreadLocal<com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Scope> originalScope=new ThreadLocal<>();
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private DataSource source;
    private org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean auditFactory;
    private JdbcPolicyReleaseStore releases;
    private JdbcPolicyPublicationService service;
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-01T00:00:00Z"));
    private final List<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord> audits = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AtomicReference<String> auditFault = new AtomicReference<>();
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };

    @BeforeEach void setup() throws Exception {
        now.set(Instant.now());
        fixture=new OwnedNativeIdentityCommandFixture();fixture.prepare();fixture.requestScope.close();fixture.requestScope=null;source=fixture.source;jdbc=fixture.jdbc;admin=fixture.admin;database=fixture.database;
        jdbc.update("UPDATE pbac_policy_head SET epoch=0 WHERE id=1");jdbc.update("DELETE FROM pbac_policy_release");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_policy_proposal_original_proof'",Integer.class),"427 must be included in the actual master");
        jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES(8,'ACTIVE')");
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,display_name) VALUES(8,'PLATFORM','Owned reviewer')");
        for(long actor:List.of(7L,8L)){
          long role=900000+actor;
          jdbc.update("INSERT INTO role(id,code,name,role_level,enabled,builtin) VALUES(?,?,?,'PLATFORM',TRUE,FALSE)",role,"OWNED_POLICY_"+actor,"Owned policy actor");
          jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at) VALUES('USER',?,?,'PLATFORM','ACTIVE','2000-01-01','2030-01-01',NOW())",actor,role);
        }
        grantActor(7,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));grantActor(7,PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));grantActor(8,PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));grantActor(8,PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
        auditFactory = new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
        auditFactory.setDataSource(source);
        auditFactory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
        auditFactory.setManagedTypes(org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(
            com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog.class.getName()));
        auditFactory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate")); auditFactory.afterPropertiesSet();
        var emf = auditFactory.getObject(); assertNotNull(emf);
        var manager = new org.springframework.orm.jpa.JpaTransactionManager(emf);
        releases = new JdbcPolicyReleaseStore(source, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), Set.of(), manager);
        releases.bootstrapIsolatedValidation(0, release(1), "fixture");
        var em = org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(emf);
        var repositories = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(em);
        var auditProxy = new org.springframework.aop.framework.ProxyFactory(new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class),
            new tools.jackson.databind.ObjectMapper(), new com.tiny.platform.infrastructure.auth.audit.service.JdbcDurableAuthorizationAuditWriter(source, () -> {})));
        auditProxy.setProxyTargetClass(true);
        auditProxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
            new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        var durableAudit = new com.tiny.platform.accesscontrol.spring.publication.PolicyPublicationDecisionAudit(
            (com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService) auditProxy.getProxy(),
            new tools.jackson.databind.ObjectMapper(),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        service = new JdbcPolicyPublicationService(new com.tiny.platform.core.oauth.security.NativeOriginalAuthenticationProof(new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,ZoneId.of("Asia/Shanghai")),com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults()), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneId.of("Asia/Shanghai")), new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,ZoneId.of("Asia/Shanghai")),clock), source, manager, releases, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), clock, ZoneId.of("Asia/Shanghai"), Duration.ofHours(24), record -> {
                audits.add(record);
                durableAudit.accept(record);
                if (record.invocation().executionPoint().equals(auditFault.get())) { throw new IllegalStateException("Audit unavailable"); }
                if ("advance-clock".equals(auditFault.get()) && record.invocation().executionPoint().equals("policy-release.approve")) {
                    now.updateAndGet(value -> value.plusSeconds(2));
                }
            }, new tools.jackson.databind.ObjectMapper());
        login(7);
    }
    void observeCrossNodeRevocation() throws Exception {
        var proposal = propose(); login(8);
        assertTrue(service.detail(proposal.id()).allowedActions().contains("approve"));
        jdbc.execute("CREATE TABLE pbac_probe_control (id INT PRIMARY KEY,stage VARCHAR(32) NOT NULL) ENGINE=InnoDB");
        jdbc.update("INSERT INTO pbac_probe_control VALUES (1,'READY')");
        System.out.println("READY BUSINESS SHARED " + database); System.out.flush();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(120);
        while (!"REVOKED".equals(jdbc.queryForObject("SELECT stage FROM pbac_probe_control WHERE id=1", String.class))) {
            if (System.nanoTime() >= deadline) { throw new IllegalStateException("Cross-node revocation not received"); }
            Thread.sleep(100);
        }
        assertFalse(service.detail(proposal.id()).allowedActions().contains("approve"));
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
        System.out.println("PASS BUSINESS SHARED current query and approval reject committed remote revocation");
    }

    @AfterEach void cleanup() {
        if(originalScope.get()!=null){originalScope.get().close();originalScope.remove();}
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();SecurityContextHolder.clearContext(); TenantContext.clear();
        if (auditFactory != null && auditFactory.getObject() != null) { auditFactory.destroy(); }
        if (database != null && database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}")) { admin.execute("DROP DATABASE `" + database + "`"); }
    }
    private static String env(String name, String fallback) {
        String value = System.getenv(name); return value == null || value.isBlank() ? fallback : value;
    }
    private void login(long id) {
        if(originalScope.get()!=null)originalScope.get().close();
        TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");
        var principal=new SecurityUser(id,null,"owned-policy-"+id,"",List.of(),true,true,true,true);
        var proof=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,id,null,clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(1200));
        originalScope.set(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(proof));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),proof.originalFactors())));
    }
    private long permissionId(String action){return jdbc.queryForObject("SELECT id FROM permission WHERE normalized_tenant_id=0 AND BINARY permission_code=BINARY ?",Long.class,action);}
    private void grantActor(long actor,String action){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE normalized_tenant_id=0 AND BINARY permission_code=BINARY ?",Integer.class,action)==0)jdbc.update("INSERT INTO permission(permission_code,permission_name,enabled) VALUES(?,?,TRUE)",action,action);
        long p=permissionId(action);jdbc.update("INSERT INTO role_permission(role_id,permission_id) VALUES(?,?)",900000+actor,p);long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,900000+actor,p);
        String condition="{\"kind\":\"equal\",\"attribute\":{\"namespace\":\"SUBJECT\",\"name\":\"id\"},\"expected\":{\"kind\":\"text\",\"value\":\""+actor+"\"}}";
        jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,1)",rp,condition);
    }
    private PolicyRelease release(long epoch) {
        return new PolicyRelease(epoch, PolicyPublication.ACTIONS(com.tiny.platform.testsupport.OperationConfigurationFixture.load()).stream().sorted().map(action -> new PolicyModel.Policy(action,
            PolicyPublication.PLATFORM, action, PolicyPublication.RESOURCE, PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())).toList(), List.of());
    }
    private String document(PolicyRelease release) { return new String(new PolicyReleaseCodec().encode(release), StandardCharsets.UTF_8); }
    private com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase.Proposal propose() { return service.propose(1, document(release(2))); }
    private void remainsPending(String id) {
        assertEquals(1, releases.readActive().epoch());
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM pbac_policy_proposal WHERE id=?", String.class, id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release", Integer.class));
    }
    @Test void businessStoredZoneMaterialExpiryBoundsProposalAndOriginalProof(){
        var until=now.get().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusSeconds(90);jdbc.update("UPDATE user_auth_credential SET expires_at=? WHERE user_id=7 AND realm_key='PLATFORM' AND authentication_type='PASSWORD'",LocalDateTime.ofInstant(until,ZoneId.of("Asia/Shanghai")));
        var proposal=propose();assertEquals(until.truncatedTo(java.time.temporal.ChronoUnit.MICROS),Instant.parse(proposal.expiresAt()));
        assertEquals(until.truncatedTo(java.time.temporal.ChronoUnit.MICROS),jdbc.queryForObject("SELECT original_until FROM pbac_policy_proposal_original_proof WHERE proposal_id=?",LocalDateTime.class,proposal.id()).toInstant(ZoneOffset.UTC));
        now.set(until.plusSeconds(1));login(8);assertThrows(AccessDeniedException.class,()->service.approve(proposal.id(),proposal.digest()));remainsPending(proposal.id());
    }
    @Test void originalProposerMaterialRotationCannotBeRenewed(){var p=propose();jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation+1 WHERE user_id=7 AND realm_key='PLATFORM' AND authentication_type='PASSWORD'");login(8);assertThrows(AccessDeniedException.class,()->service.approve(p.id(),p.digest()));remainsPending(p.id());}
    @Test void currentBuiltinRiskAndIndependentOriginalProposerExpiry(){
        var rules=release(1).policies().stream().map(p->p.action().equals(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))?new PolicyModel.Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),new PolicyModel.Equal(com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")),p.obligations()):p).toList();
        jdbc.update("UPDATE pbac_policy_head SET epoch=0 WHERE id=1");jdbc.update("DELETE FROM pbac_policy_release");releases.bootstrapIsolatedValidation(0,new PolicyRelease(1,rules,List.of()),"owned-explicit-existing-risk-control");
        var p=service.propose(1,document(new PolicyRelease(2,rules,List.of())));assertTrue(Instant.parse(p.expiresAt()).isBefore(now.get().plusSeconds(301)));now.updateAndGet(n->n.plusSeconds(301));login(8);
        assertThrows(AccessDeniedException.class,()->service.approve(p.id(),p.digest()));remainsPending(p.id());
    }
    @Test void proposerRolePermissionRegrantCannotReviveOriginalProposal(){var p=propose();jdbc.update("DELETE FROM role_permission WHERE role_id=900007 AND permission_id=?",permissionId(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));grantActor(7,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));login(8);assertThrows(AccessDeniedException.class,()->service.approve(p.id(),p.digest()));remainsPending(p.id());}
    @Test void originalProposerStrongRevocationCannotBeBorrowedFromReviewer(){var p=propose();jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=7 AND scope_type='GLOBAL'");login(8);assertThrows(AccessDeniedException.class,()->service.approve(p.id(),p.digest()));remainsPending(p.id());}
    @Test void originalProofCannotBeOverwrittenOrAdopted(){var p=propose();assertThrows(RuntimeException.class,()->jdbc.update("UPDATE pbac_policy_proposal_original_proof SET subject_id=8 WHERE proposal_id=?",p.id()));login(8);service.approve(p.id(),p.digest());assertEquals(2,releases.readActive().epoch());}
    @Test void independentReviewerAtomicallyPublishesTheStoredCandidate() {
        var proposal = propose(); remainsPending(proposal.id());
        assertEquals(1, service.list(0, 20).items().size());
        assertEquals(Set.of("propose"), service.list(0, 20).allowedActions());
        assertFalse(service.detail(proposal.id()).allowedActions().contains("approve"));
        login(8);
        assertEquals(Set.of(), service.list(0, 20).allowedActions());
        assertTrue(service.detail(proposal.id()).allowedActions().contains("approve"));
        service.approve(proposal.id(), proposal.digest());
        assertEquals(2, releases.readActive().epoch());
        assertEquals("APPLIED", service.detail(proposal.id()).status());
        assertEquals(2L, service.detail(proposal.id()).approvedEpoch());
        assertEquals(8L, jdbc.queryForObject("SELECT approved_by FROM pbac_policy_proposal", Long.class));
    }
    @Test void selfReviewAndRevokedProposerCannotPublish() {
        var proposal = propose();
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
        assertTrue(audits.stream().anyMatch(record -> record.invocation().executionPoint().equals("policy-release.approve")
            && record.policyEpoch() == 1 && record.decision().outcome() == PolicyModel.Outcome.DENY));
        login(8);
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE principal_id=7");
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }
    @Test void reviewerGrantIsReloadedDespiteUnchangedAuthentication() {
        var proposal = propose(); login(8);
        jdbc.update("DELETE FROM role_permission WHERE role_id=900008 AND permission_id=?",permissionId(PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        assertFalse(service.detail(proposal.id()).allowedActions().contains("approve"));
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }
    @Test void documentReadsRequireIndependentReadAuthority() {
        var proposal = propose();
        jdbc.update("DELETE FROM role_permission WHERE role_id=900007 AND permission_id=?",permissionId(PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        assertThrows(AccessDeniedException.class, () -> service.detail(proposal.id()));
        assertThrows(AccessDeniedException.class, () -> service.list(0, 20));
        assertEquals(2, audits.stream().filter(record -> record.decision().outcome() == PolicyModel.Outcome.DENY
            && record.invocation().executionPoint().equals("policy-release.read") && record.policyEpoch() == 1).count());
    }
    @Test void wrongDigestAndExpiredProposalDoNotMutateHeadOrProposal() {
        var proposal = propose(); login(8);
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), "f".repeat(64)));
        remainsPending(proposal.id()); now.updateAndGet(value -> value.plus(Duration.ofHours(25)));
        login(8);assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }
    @Test void durableRejectionSurvivesRollbackAndAuditFailureBlocksPublishing() {
        var proposal = propose(); login(8);
        jdbc.update("DELETE FROM role_permission WHERE role_id=900008 AND permission_id=?",permissionId(PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE result='DENY' AND resource_permission=?",
            Integer.class, PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        String detail = jdbc.queryForObject("SELECT event_detail FROM authorization_audit_log WHERE result='DENY'", String.class);
        assertTrue(detail.contains(proposal.id())); assertEquals(1, new tools.jackson.databind.ObjectMapper().readTree(detail).get("policyEpoch").asLong());
        grantActor(8,PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
        jdbc.execute("DROP TABLE authorization_audit_log");
        assertThrows(RuntimeException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }

    @Test void candidateCannotChangeItsOwnControlPolicyAndInactiveActorCannotPropose() {
        assertThrows(AccessDeniedException.class, () -> service.propose(1, document(new PolicyRelease(2, List.of(), List.of()))));
        jdbc.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=7");
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class, this::propose);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_proposal", Integer.class));
    }
    @Test void auditFailureAndCommitTimeExpiryRollBackPublication() {
        var proposal = propose(); login(8); auditFault.set("policy-release.approve");
        assertThrows(IllegalStateException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id()); auditFault.set("advance-clock");
        assertThrows(AccessDeniedException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }
    @Test void concurrentBaseEpochProposalsCannotBothPublish() throws Exception {
        var first = propose(); var second = propose(); login(8); // Prepare real independent reviewer material before competing request threads.
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var attempts = List.of(first, second).stream().map(proposal -> workers.submit(() -> {
                login(8);
                try {
                    if (!start.await(5, java.util.concurrent.TimeUnit.SECONDS)) { throw new AssertionError("Publication worker timeout"); }
                    service.approve(proposal.id(), proposal.digest()); return true;
                } catch (com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase.PublicationConflict expected) { return false; }
                finally { SecurityContextHolder.clearContext(); TenantContext.clear(); }
            })).toList();
            start.countDown();
            int published = 0;
            for (var attempt : attempts) { if (attempt.get(15, java.util.concurrent.TimeUnit.SECONDS)) { published++; } }
            assertEquals(1, published);
        } finally { start.countDown(); }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_proposal WHERE status='APPLIED'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_proposal WHERE status='PENDING'", Integer.class));
        assertEquals(2, releases.readActive().epoch());
    }
    @Test void corruptStoredDocumentNeverBecomesAnApprovedCandidate() {
        var proposal = propose(); login(8);
        jdbc.update("UPDATE pbac_policy_proposal SET digest=? WHERE id=?", "f".repeat(64), proposal.id());
        assertThrows(IllegalStateException.class, () -> service.approve(proposal.id(), proposal.digest()));
        remainsPending(proposal.id());
    }
    @Test void tenantAndAnonymousInternalCallsAreRejected() {
        TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveScopeId(1L); TenantContext.setActiveTenantId(1L);
        assertThrows(AccessDeniedException.class, this::propose);
        SecurityContextHolder.clearContext(); TenantContext.clear();
        assertThrows(AccessDeniedException.class, () -> service.list(0, 20));
        assertEquals(2, audits.stream().filter(record -> record.decision().outcome() == PolicyModel.Outcome.DENY
            && record.policyEpoch() == 0).count());
    }
    @Test void actualHttpControllerExecutesPublicationAndDeniesCurrentRevocation() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.pbac.PolicyPublicationController(service))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PolicyPublicationExceptionHandler()).build();
        var body = new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("expectedEpoch", 1, "document", document(release(2))));
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/policies/proposals")
            .contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated()).andReturn();
        var result = new tools.jackson.databind.ObjectMapper().readTree(response.getResponse().getContentAsString());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/policies/proposals")
            .contentType("application/json").content("{\"expectedEpoch\":1,\"document\":\"not-json\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        login(8); jdbc.update("DELETE FROM role_permission WHERE role_id=900008 AND permission_id=?",permissionId(PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/policies/proposals/" + result.get("id").asText() + "/approve")
            .contentType("application/json").content("{\"reviewedDigest\":\"" + result.get("digest").asText() + "\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        remainsPending(result.get("id").asText());
    }
}
