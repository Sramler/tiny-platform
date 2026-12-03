package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformRoleAssignmentEffectsTest {
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final PolicyRelease RELEASE=new PolicyRelease(14,List.of(),List.of());
    private static final String DIGEST="a".repeat(64);
    private RoleAssignmentEffects.Report report(boolean possible,RoleAssignmentEffects.Status... statuses) {
        var entries=new ArrayList<RoleAssignmentEffects.Entry>();
        for(var status:statuses)entries.add(new RoleAssignmentEffects.Entry(7,1040,entries.size()+1,"access:role:read","role",status));
        return new RoleAssignmentEffects.Report(DIGEST,7,SCOPE,List.of(1040L),14,entries,possible);
    }
    @Test void directGrantCannotConfirmUnactivatedRoleAndRevocationNeedsNoReview() {
        var registry=mock(OperationRegistry.class);
        var executor=new JdbcPlatformRoleChanges(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),r->{},r->{});
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L))))
                .thenReturn(report(false,RoleAssignmentEffects.Status.UNACTIVATED));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->executor.reviewAssignments(RELEASE,7,SCOPE,new PlatformRoleDelta(List.of(1040L),List.of(),DIGEST)));
            executor.reviewAssignments(RELEASE,7,SCOPE,new PlatformRoleDelta(List.of(),List.of(1040L)));
            effects.verify(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L))),times(1));
        }
    }
    @Test void approvalRebuildsRecipientReportAndRejectsOldConfirmation() {
        var registry=mock(OperationRegistry.class);
        var executor=new JdbcPlatformRoleApprovalExecutor(mock(DataSource.class),mock(JdbcPolicyReleaseStore.class),registry,mock(PlatformRoleGrantReader.class),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),r->{},mock(PlatformRoleApprovalMutationAudit.class));
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L))))
                .thenReturn(report(true,RoleAssignmentEffects.Status.AVAILABLE,RoleAssignmentEffects.Status.SUBJECT_EXCLUDED));
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->executor.reviewAssignment(RELEASE,7,1040,"b".repeat(64)));
            assertDoesNotThrow(()->executor.reviewAssignment(RELEASE,7,1040,DIGEST));
            effects.verify(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L))),times(2));
        }
    }
    @Test void approvalReportUsesThePersistedExpiry() {
        var registry=mock(OperationRegistry.class);var end=Instant.parse("2026-11-10T00:30:00Z");
        var executor=new JdbcPlatformRoleApprovalExecutor(mock(DataSource.class),mock(JdbcPolicyReleaseStore.class),registry,mock(PlatformRoleGrantReader.class),Clock.fixed(end.minusSeconds(1800),ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),r->{},mock(PlatformRoleApprovalMutationAudit.class));
        try(var effects=mockStatic(JdbcRoleAssignmentEffects.class)) {
            effects.when(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L)),eq(end)))
                .thenReturn(report(true,RoleAssignmentEffects.Status.CONDITIONAL));
            assertDoesNotThrow(()->executor.reviewAssignment(RELEASE,7,1040,DIGEST,end));
            effects.verify(()->JdbcRoleAssignmentEffects.assess(any(JdbcTemplate.class),eq(registry),eq(RELEASE),eq(7L),eq(SCOPE),eq(List.of(1040L)),eq(end)));
        }
    }

}
