package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PolicyApprovalAuthorizationOrderTest {
 @ParameterizedTest @ValueSource(strings={"d6f841fc-b2f5-46d5-aaa0-df03606acde6","00000000-0000-0000-0000-000000000001"})
 void missingApprovalSourceRejectsBeforeProposalLookupOrVersionPublication(String proposalId) {
  Instant now=Instant.parse("2026-10-22T00:00:00Z");
  var source=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);
  when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var releases=mock(JdbcPolicyReleaseStore.class);
  when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(13,List.of(),List.of()));
  List<PbacExecutionService.AuditRecord> audits=new ArrayList<>();
  var service=new JdbcPolicyPublicationService(mock(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.class), mock(com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.class), mock(com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider.class), source, manager, releases, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), Clock.fixed(now,ZoneOffset.UTC), ZoneId.of("Asia/Shanghai"), Duration.ofMinutes(5), audits::add, new tools.jackson.databind.ObjectMapper());
  var jdbc=mock(JdbcTemplate.class);ReflectionTestUtils.setField(service,"jdbc",jdbc);
  ReflectionTestUtils.setField(service,"sourceFence",mock(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.class));
  var evidence=mock(PolicyProposalOriginalEvidence.class);ReflectionTestUtils.setField(service,"originalEvidence",evidence);
  var original=mock(VerifiedCredentialContext.Snapshot.class);
  when(original.scopeId()).thenReturn(null);when(original.tenantId()).thenReturn(null);when(original.subjectId()).thenReturn(1481L);when(original.kind()).thenReturn(VerifiedCredentialContext.Kind.REQUEST);when(original.scopeType()).thenReturn("PLATFORM");
  when(evidence.current(original,PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),now)).thenReturn(new PolicyProposalOriginalEvidence.Current(List.of(),now.plusSeconds(300)));
  var auth=new UsernamePasswordAuthenticationToken("1481","unused",List.of());SecurityContextHolder.getContext().setAuthentication(auth);
  try(var actors=mockStatic(CurrentSubjectIdentity.class);var tenantResponse=mockStatic(ActiveTenantResponseSupport.class);var tenants=mockStatic(TenantContext.class);var originals=mockStatic(VerifiedCredentialContext.class)) {
   actors.when(()->CurrentSubjectIdentity.resolveUserId(auth)).thenReturn(1481L);
   tenantResponse.when(()->ActiveTenantResponseSupport.resolveActiveTenantId(auth)).thenReturn(null);
   tenants.when(TenantContext::getActiveScopeType).thenReturn("PLATFORM");
   tenants.when(TenantContext::getActiveScopeId).thenReturn(null);tenants.when(TenantContext::getActiveTenantId).thenReturn(null);
   originals.when(VerifiedCredentialContext::current).thenReturn(original);
   var denied=assertThrows(AccessDeniedException.class,()->service.approve(proposalId,"a".repeat(64)));
   assertEquals("Current native publication source required",denied.getMessage());
   verify(evidence).current(original,PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),now);
   verifyNoMoreInteractions(evidence);
   assertTrue(mockingDetails(jdbc).getInvocations().stream().allMatch(i->i.getMethod().getName().equals("queryForList")),"Only source locks may execute; no proposal lookup or mutation");
   assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(i->i.getArgument(0,String.class).contains("FOR UPDATE")),"Approval detail preflight must not hold its actor exclusively before inspecting the other party");
   verify(releases).readActiveForExecution();verifyNoMoreInteractions(releases);
   assertEquals(1,audits.size());assertEquals("policy-release.approve",audits.getFirst().invocation().executionPoint());assertEquals(PolicyModel.Outcome.DENY,audits.getFirst().decision().outcome());
  } finally {SecurityContextHolder.clearContext();}
 }
}
