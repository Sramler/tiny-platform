package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.domain.RequirementAwareAuditDetail;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditEventType;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.atLeastOnce;

class AuthorizationAuditServiceTest {

    @Test
    void exportManifestVerificationWritesAuditWithOriginalActorAndScope() {
        var repository = mock(AuthorizationAuditLogRepository.class);
        var service = new AuthorizationAuditService(repository, new ObjectMapper(), mock(DurableAuthorizationAuditWriter.class));
        var entry = service.logNativeExportMutation(1481L, "PLATFORM", null, java.util.UUID.randomUUID(),
                "ROW_MANIFEST_VERIFIED", "sheet=0,expected=100000,actual=100000");
        assertThat(entry.getActorUserId()).isEqualTo(1481L);
        assertThat(entry.getScopeType()).isEqualTo("PLATFORM");
        assertThat(entry.getResourcePermission()).isEqualTo("ROW_MANIFEST_VERIFIED");
        verify(repository).save(entry);
        verify(repository).flush();
    }

    @Test
    void sourcePreconditionUsesVerifiedActorAndActualDomainWithoutClaimingAnObjectDecision() {
        var repository=mock(AuthorizationAuditLogRepository.class);
        var writer=mock(DurableAuthorizationAuditWriter.class);
        when(writer.append(any(AuthorizationAuditLog.class))).thenAnswer(invocation->invocation.getArgument(0));
        var service=new AuthorizationAuditService(repository,new ObjectMapper(),writer);
        for(Long tenant:new Long[]{null,7L}){
            var entry=service.logSourcePreconditionRejection(3289L,tenant,"workflow-content","workflow:content:validate","{\"policyEpoch\":17}");
            assertThat(entry.getActorUserId()).isEqualTo(3289L);
            assertThat(entry.getTenantId()).isEqualTo(tenant);assertThat(entry.getScopeId()).isEqualTo(tenant);
            assertThat(entry.getScopeType()).isEqualTo(tenant==null?"PLATFORM":"TENANT");
            assertThat(entry.getModule()).isEqualTo("workflow-content");
            assertThat(entry.getResourcePermission()).isEqualTo("workflow:content:validate");
            assertThat(entry.getEventType()).isEqualTo("PBAC_SOURCE_PRECONDITION");
            assertThat(entry.getResult()).isEqualTo("NOT_APPLICABLE");
            assertThat(entry.getResultReason()).isEqualTo("SOURCE_PRECONDITION_REJECTED");
            assertThat(entry.getRoleId()).isNull();assertThat(entry.getTargetUserId()).isNull();
        }
        assertThat(service.logSourcePreconditionRejection(3289L,null,"access:ui-action:view","{}").getModule()).isEqualTo("leaf-carrier");
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void delegatedTenantProvisionUsesTheActualDomainAndFlushesInOwningTransaction() {
        var repository = mock(AuthorizationAuditLogRepository.class);
        var service = new AuthorizationAuditService(repository, new ObjectMapper(), mock(DurableAuthorizationAuditWriter.class));
        var entry = service.logDelegatedWorkflowMutation(7L, "tenant-provision", "create", "{\"commandId\":\"owned\"}");
        assertThat(entry.getActorUserId()).isEqualTo(7L);
        verify(repository).save(entry);
        verify(repository).flush();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> service.logDelegatedWorkflowMutation(7L, "unregistered-domain", "create", "{}"));
    }

    @Test
    void delegatedAuditFlushFailureCannotReturnSuccessfulMutationEvidence() {
        var repository = mock(AuthorizationAuditLogRepository.class);
        var service = new AuthorizationAuditService(repository, new ObjectMapper(), mock(DurableAuthorizationAuditWriter.class));
        org.mockito.Mockito.doThrow(new IllegalStateException("owned audit unavailable")).when(repository).flush();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> service.logDelegatedWorkflowMutation(7L, "tenant-provision", "create", "{}"));
    }


    @Test
    void log_shouldPersistVerifiedBearerSubjectId() {
        var repository = mock(AuthorizationAuditLogRepository.class);
        var writer = mock(DurableAuthorizationAuditWriter.class);
        when(writer.append(any(AuthorizationAuditLog.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var token = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "RS256").subject("reviewer").claim("userId", 7L).build();
        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        context.setAuthentication(new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
            token, List.of(), "reviewer"));
        try {
            var saved = new AuthorizationAuditService(repository, new ObjectMapper(), writer)
                .log("PBAC_DECISION", null, null, null, "PLATFORM", null, "role-approval", "approve", "{}", "ALLOW", "test");
            assertThat(saved.getActorUserId()).isEqualTo(7L);
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }

    @Test
    void logRequirementAware_shouldPersistAllowDetail() throws Exception {
        AuthorizationAuditLogRepository repository = mock(AuthorizationAuditLogRepository.class);
        var writer = mock(DurableAuthorizationAuditWriter.class);
        when(writer.append(any(AuthorizationAuditLog.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AuthorizationAuditService service = new AuthorizationAuditService(repository, new ObjectMapper(), writer);
        RequirementAwareAuditDetail detail = new RequirementAwareAuditDetail(
            "menu",
            10L,
            2,
            List.of("system:user:list"),
            List.of(),
            List.of(),
            "ALLOW",
            "REQUIREMENT_GROUP_SATISFIED"
        );

        AuthorizationAuditLog saved = service.logRequirementAware(
            AuthorizationAuditEventType.REQUIREMENT_AWARE_ACCESS,
            9L,
            "requirement-aware",
            detail
        );

        verify(writer, atLeastOnce()).append(any(AuthorizationAuditLog.class));
        assertThat(saved.getResult()).isEqualTo("SUCCESS");

        ObjectMapper om = new ObjectMapper();
        JsonNode node = om.readTree(saved.getEventDetail());
        assertThat(node.get("carrierType").asText()).isEqualTo("menu");
        assertThat(node.get("requirementGroup").asInt()).isEqualTo(2);
        assertThat(node.get("matchedPermissionCodes").isArray()).isTrue();
        assertThat(node.get("matchedPermissionCodes").get(0).asText()).isEqualTo("system:user:list");
        assertThat(node.get("decision").asText()).isEqualTo("ALLOW");
    }

    @Test
    void logRequirementAware_shouldPersistDenyDetail() throws Exception {
        AuthorizationAuditLogRepository repository = mock(AuthorizationAuditLogRepository.class);
        var writer = mock(DurableAuthorizationAuditWriter.class);
        when(writer.append(any(AuthorizationAuditLog.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AuthorizationAuditService service = new AuthorizationAuditService(repository, new ObjectMapper(), writer);
        RequirementAwareAuditDetail detail = new RequirementAwareAuditDetail(
            "ui_action",
            22L,
            1,
            List.of(),
            List.of("system:user:create"),
            List.of(),
            "DENY",
            "REQUIREMENT_NOT_SATISFIED"
        );

        AuthorizationAuditLog saved = service.logRequirementAware(
            AuthorizationAuditEventType.REQUIREMENT_AWARE_ACCESS,
            9L,
            "requirement-aware",
            detail
        );

        assertThat(saved.getResult()).isEqualTo("DENIED");

        ObjectMapper om = new ObjectMapper();
        JsonNode node = om.readTree(saved.getEventDetail());
        assertThat(node.get("carrierType").asText()).isEqualTo("ui_action");
        assertThat(node.get("requirementGroup").asInt()).isEqualTo(1);
        assertThat(node.get("matchedPermissionCodes").isArray()).isTrue();
        assertThat(node.get("decision").asText()).isEqualTo("DENY");
    }
}
