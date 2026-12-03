package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Tests the final write phase after caller authorization/constraints; no database or account mutation. */
class TenantRoleAssignmentEffectsTest {
    private static final Scope SCOPE=new Scope(ScopeKind.TENANT,"7");
    private static final PolicyRelease RELEASE=new PolicyRelease(14,List.of(),List.of());
    private static final LocalDateTime NOW=LocalDateTime.of(2026,10,27,0,0);
    private static final String DIGEST="a".repeat(64), STALE="b".repeat(64);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final OperationRegistry registry=mock(OperationRegistry.class);
    private <T> T writer(Class<T> type) {
        T result=mock(type,CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(result,"jdbc",jdbc);ReflectionTestUtils.setField(result,"registry",registry);return result;
    }
    private RoleAssignmentEffects.Entry entry(long user,RoleAssignmentEffects.Status status) {
        return new RoleAssignmentEffects.Entry(user,1397,50300,"numbering:rule:read","numbering-rule",status);
    }
    private RoleAssignmentEffects.Report report(boolean canConfirm,RoleAssignmentEffects.Entry...entries) {
        return new RoleAssignmentEffects.Report(DIGEST,0,SCOPE,List.of(1397L),14,List.of(entries),canConfirm);
    }
    @Test void inactiveRoleCannotInsertOrActivateEvenWithMatchingDigest() {
        var target=writer(JdbcUserRoleAssignments.class);
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,RELEASE,SCOPE,Map.of(42L,List.of(1397L))))
                .thenReturn(report(false,entry(42,RoleAssignmentEffects.Status.UNACTIVATED)));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->target.insertConfirmedAssignments(42,7,1,new UserRoleDelta(List.of(1397L),List.of(),DIGEST),RELEASE,SCOPE,NOW));
            verifyNoInteractions(jdbc);
        }
    }
    @Test void partialRoleNeedsExactManualAcknowledgementAndThenOnlyInsertsAssignment() {
        var target=writer(JdbcUserRoleAssignments.class);
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,RELEASE,SCOPE,Map.of(42L,List.of(1397L))))
                .thenReturn(report(true,entry(42,RoleAssignmentEffects.Status.AVAILABLE),entry(42,RoleAssignmentEffects.Status.UNACTIVATED)));
            for(String digest:Arrays.asList(null,STALE))assertThrows(RoleAssignmentEffects.ReviewRequired.class,
                ()->target.insertConfirmedAssignments(42,7,1,new UserRoleDelta(List.of(1397L),List.of(),digest),RELEASE,SCOPE,NOW));
            verifyNoInteractions(jdbc);
            target.insertConfirmedAssignments(42,7,1,new UserRoleDelta(List.of(1397L),List.of(),DIGEST),RELEASE,SCOPE,NOW);
            assertEquals(1,mockingDetails(jdbc).getInvocations().size());
            assertTrue(mockingDetails(jdbc).getInvocations().iterator().next().getArgument(0).toString().startsWith("INSERT INTO role_assignment"));
        }
    }
    @Test void multiRecipientFailurePrecedesEveryInsertAndReviewCoversWholeBatch() {
        var target=writer(JdbcRoleMemberChanges.class);var additions=Map.of(42L,List.of(1397L),43L,List.of(1397L));
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,RELEASE,SCOPE,additions))
                .thenReturn(report(false,entry(42,RoleAssignmentEffects.Status.AVAILABLE),entry(43,RoleAssignmentEffects.Status.SUBJECT_EXCLUDED)));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->target.insertConfirmedAssignments(1397,7,1,new RoleMemberDelta(List.of(42L,43L),List.of(),DIGEST),RELEASE,SCOPE,NOW));
            effects.verify(()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,RELEASE,SCOPE,additions));verifyNoInteractions(jdbc);
        }
    }
    @Test void multiRecipientConditionalRoleRequiresFreshDigest() {
        var target=writer(JdbcRoleMemberChanges.class);var additions=Map.of(42L,List.of(1397L),43L,List.of(1397L));
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,RELEASE,SCOPE,additions))
                .thenReturn(report(true,entry(42,RoleAssignmentEffects.Status.CONDITIONAL),entry(43,RoleAssignmentEffects.Status.AVAILABLE)));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->target.insertConfirmedAssignments(1397,7,1,new RoleMemberDelta(List.of(42L,43L),List.of(),STALE),RELEASE,SCOPE,NOW));
            verifyNoInteractions(jdbc);
            target.insertConfirmedAssignments(1397,7,1,new RoleMemberDelta(List.of(42L,43L),List.of(),DIGEST),RELEASE,SCOPE,NOW);
            assertEquals(2,mockingDetails(jdbc).getInvocations().size());
            assertTrue(mockingDetails(jdbc).getInvocations().stream().allMatch(i->i.getArgument(0).toString().startsWith("INSERT INTO role_assignment")));
            for(var invocation:mockingDetails(jdbc).getInvocations()) {
                String sql=invocation.getArgument(0);
                assertEquals(sql.chars().filter(c->c=='?').count(),((Object[])invocation.getRawArguments()[1]).length,
                    "Every insert must bind exactly one value per placeholder");
            }
        }
    }
    @Test void revokeOnlyDoesNotAssessOrActivateSources() {
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            writer(JdbcUserRoleAssignments.class).insertConfirmedAssignments(42,7,1,new UserRoleDelta(List.of(),List.of(99L)),RELEASE,SCOPE,NOW);
            writer(JdbcRoleMemberChanges.class).insertConfirmedAssignments(1397,7,1,new RoleMemberDelta(List.of(),List.of(99L)),RELEASE,SCOPE,NOW);
            effects.verifyNoInteractions();verifyNoInteractions(jdbc);
        }
    }
}
