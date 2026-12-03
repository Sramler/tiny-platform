package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.security.access.AccessDeniedException;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformRoleApplicationCandidatesTest {
    PlatformRoleLookupService catalog=mock(PlatformRoleLookupService.class);
    PlatformRoleAssignmentRequestService requests=mock(PlatformRoleAssignmentRequestService.class);
    RoleAssignmentSyncService sources=mock(RoleAssignmentSyncService.class);
    PlatformRoleApplicationCandidates candidates=new PlatformRoleApplicationCandidates(catalog,requests,sources);
    PlatformRoleOptionDto role(long id) {return new PlatformRoleOptionDto(id,"R"+id,"Role",null,true,false,"HIGH","ONE_STEP");}
    @Test void onlyCurrentPrecheckedRolesAreReturned() {
        when(catalog.findOptions(null,20)).thenReturn(List.of(role(1),role(2),role(3),role(4)));
        doThrow(new AccessDeniedException("managed source")).when(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,2L,"GRANT",null));
        doThrow(BusinessException.validationError("already held")).when(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,3L,"GRANT",null));
        doThrow(BusinessException.conflict("pending request")).when(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,4L,"GRANT",null));
        assertEquals(List.of(role(1)),candidates.find(9L,"GRANT",null,20));
    }
    @Test void revokeUsesSameCurrentApplicationPrecheck() {
        when(catalog.findAssignedOptions(9L,null,0L,20)).thenReturn(List.of(role(1)));
        var source=mock(com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource.class);
        when(source.getAssignmentId()).thenReturn(81L);when(source.getRevision()).thenReturn(4L);
        when(source.getStartTime()).thenReturn(java.time.LocalDateTime.of(2020,1,1,0,0));when(source.getEndTime()).thenReturn(java.time.LocalDateTime.of(2020,1,2,0,0));
        when(source.getStatus()).thenReturn("ACTIVE");when(sources.platformSources(9L,1L)).thenReturn(List.of(source));
        var result=candidates.find(9L,"REVOKE",null,20);
        verify(catalog, never()).findOptions(any(), anyInt());
        assertEquals(1,result.size());assertEquals(81L,result.getFirst().assignmentId());assertEquals(4L,result.getFirst().assignmentRevision());
        assertEquals("ACTIVE",result.getFirst().assignmentStatus());
        assertEquals("EXPIRED",result.getFirst().assignmentEffectiveStatus());
        verify(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,1L,"REVOKE",null,null,null,81L,4L));
        doThrow(new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(
            new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION",
                java.util.Set.of(), java.util.Set.of(), java.util.Set.of())))
            .when(requests).precheck(any());
        assertEquals(List.of(),candidates.find(9L,"REVOKE",null,20));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"ACTIVE,SCHEDULED", "DISABLED,DISABLED"})
    void nonEffectiveAssignmentsStillUseExactRevocationPrecheck(String stored, String effective) {
        when(catalog.findAssignedOptions(9L,null,0L,20)).thenReturn(List.of(role(1)));
        var source=mock(com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource.class);
        when(source.getAssignmentId()).thenReturn(81L);
        when(source.getRevision()).thenReturn(4L);
        when(source.getStartTime()).thenReturn(java.time.LocalDateTime.of(2099,1,1,0,0));
        when(source.getStatus()).thenReturn(stored);
        when(sources.platformSources(9L,1L)).thenReturn(List.of(source));

        var option=candidates.find(9L,"REVOKE",null,20).getFirst();

        assertEquals(stored,option.assignmentStatus());
        assertEquals(effective,option.assignmentEffectiveStatus());
        verify(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,1L,"REVOKE",null,null,null,81L,4L));
    }
    @Test void deniedRoleDoesNotConsumeTheRevocationResultLimit() {
        when(catalog.findAssignedOptions(9L, "role", 0L, 1)).thenReturn(List.of(role(1)));
        when(catalog.findAssignedOptions(9L, "role", 1L, 1)).thenReturn(List.of(role(2)));
        when(sources.platformSources(9L, 1L)).thenThrow(new AccessDeniedException("managed role"));
        var source = mock(com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource.class);
        when(source.getAssignmentId()).thenReturn(82L);
        when(source.getRevision()).thenReturn(5L);
        when(sources.platformSources(9L, 2L)).thenReturn(List.of(source));

        var result = candidates.find(9L, "REVOKE", "role", 1);

        assertEquals(82L, result.getFirst().assignmentId());
        verify(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,2L,"REVOKE",null,null,null,82L,5L));
    }
    @Test void catalogDenialAndInfrastructureFailureDoNotBecomeEmptySuccess() {
        when(catalog.findOptions(null,20)).thenThrow(new AccessDeniedException("catalog"));
        assertThrows(AccessDeniedException.class,()->candidates.find(9L,"GRANT",null,20));
        reset(catalog);when(catalog.findOptions(null,20)).thenReturn(List.of(role(1)));
        doThrow(new IllegalStateException("database unavailable")).when(requests).precheck(any());
        assertThrows(IllegalStateException.class,()->candidates.find(9L,"GRANT",null,20));
    }
    @Test void partialRoleRemainsCandidateButAllBlockedRoleIsExcludedWithoutAcknowledgingEither() {
        when(catalog.findOptions(null,20)).thenReturn(List.of(role(1),role(2),role(3)));
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var partial=new RoleAssignmentEffects.Report("a".repeat(64),9,scope,List.of(1L),14,List.of(
            new RoleAssignmentEffects.Entry(9,1,11,"read","object",RoleAssignmentEffects.Status.CONDITIONAL),
            new RoleAssignmentEffects.Entry(9,1,12,"write","object",RoleAssignmentEffects.Status.UNACTIVATED)),true);
        var blocked=new RoleAssignmentEffects.Report("b".repeat(64),9,scope,List.of(2L),14,List.of(
            new RoleAssignmentEffects.Entry(9,2,21,"read","object",RoleAssignmentEffects.Status.SUBJECT_EXCLUDED)),false);
        var partialRequest=new PlatformRoleAssignmentRequestSubmitDto(9L,1L,"GRANT",null);
        var blockedRequest=new PlatformRoleAssignmentRequestSubmitDto(9L,2L,"GRANT",null);
        doThrow(new RoleAssignmentEffects.ReviewRequired(partial)).when(requests).precheck(partialRequest);
        doThrow(new RoleAssignmentEffects.ReviewRequired(blocked)).when(requests).precheck(blockedRequest);
        assertEquals(List.of(role(1),role(3)),candidates.find(9L,"GRANT",null,20));
        verify(requests).precheck(partialRequest);
        verify(requests).precheck(blockedRequest);
        verify(requests).precheck(new PlatformRoleAssignmentRequestSubmitDto(9L,3L,"GRANT",null));
        verifyNoMoreInteractions(requests);
        // The read-only candidate lookup did not mutate or auto-confirm the original request.
        assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->requests.precheck(partialRequest));
    }
    @Test void invalidTargetOrActionNeverQueries() {
        assertThrows(BusinessException.class,()->candidates.find(null,"GRANT",null,20));
        assertThrows(BusinessException.class,()->candidates.find(9L,"INVALID",null,20));
        verifyNoInteractions(catalog,requests);
    }
}
