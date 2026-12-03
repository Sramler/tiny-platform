package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.*;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionInvalidator;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoleNavigationGrantsTest {
    final RolePermissionChanges changes=mock(RolePermissionChanges.class);
    final GrantConditionCommands conditions=mock(GrantConditionCommands.class);
    final RoleNavigationGrants service=new RoleNavigationGrants(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(RoleQueries.class),
        mock(RolePermissionQueries.class),changes,conditions,mock(MenuConfigVersionInvalidator.class),mock(AuthorizationAuditService.class),new ObjectMapper());
    static Node node(String kind,Requirement... requirements) { return new Node("UI_ACTION".equals(kind)?"UI_ACTION:4":"MENU:4","MENU:2","查看",kind,"/page","view",true,List.of(requirements)); }
    @Test void inconsistentPageRequirementsDoNotExposeItsOwnPermissionAsStandalone() {
        var broken = new Node("UI_ACTION:4", "MENU:2", "编辑", "UI_ACTION", "/page", "edit", true,
            List.of(), false, "Conflicting requirements", "revision", List.of(1L), List.of());
        var ready = node("MENU", new Requirement(0, 2, false));
        assertEquals(List.of(3L), RoleNavigationGrants.excludePagePermissions(
            List.of(1L, 2L, 3L), List.of(broken, ready)));
    }
    @Test void wholeBranchRevocationUsesOneDelegationDecisionWithEveryDistinctBoundPermission() {
        service.authorizeRemovals(7,List.of(
            node("DIRECTORY",new Requirement(1,999,false)),
            node("MENU",new Requirement(1,1,false),new Requirement(1,2,false)),
            node("UI_ACTION",new Requirement(1,2,false),new Requirement(1,3,false),new Requirement(1,4,true))),
            Set.of("MENU:4","UI_ACTION:4"),Set.of(1L,2L,4L,999L));
        verify(changes).authorizeNavigation(7,List.of(),List.of(1L,2L));
        verifyNoMoreInteractions(changes);
        verifyNoInteractions(conditions);
    }
    @Test void directoryOnlyRevocationStillRequiresRoleChangeAuthorization() {
        doThrow(new AccessDeniedException("role denied")).when(changes).authorizeNavigation(7,List.of(),List.of());
        assertThrows(AccessDeniedException.class,()->service.authorizeRemovals(7,
            List.of(node("DIRECTORY",new Requirement(1,999,false))),Set.of("MENU:4"),Set.of(999L)));
    }
    @Test void requiresACompleteGroupRatherThanUnionOfDifferentGroups() {
        var node=node("UI_ACTION",new Requirement(1,1,false),new Requirement(1,2,false),new Requirement(2,3,false),new Requirement(2,4,false));
        assertThrows(AccessDeniedException.class,()->service.prove(7,node,Set.of(1L,4L),Set.of(1L,4L),false));
        verifyNoInteractions(changes,conditions);
    }
    @Test void oneCompleteAlternativeDoesNotRequireAllOtherAlternativePermissions() {
        var node=node("MENU",new Requirement(1,1,false),new Requirement(2,2,false),new Requirement(2,3,false));
        service.prove(7,node,Set.of(2L,3L),Set.of(2L,3L),false);
        verify(conditions).verifyExistingNavigationGrants(7,List.of(2L,3L));
        verify(changes).authorizeNavigation(7,List.of(2L,3L),List.of());
    }
    @Test void hiddenBindingCannotSatisfyNegatedRequirement() {
        var node=node("UI_ACTION",new Requirement(1,1,false),new Requirement(1,2,true));
        assertThrows(AccessDeniedException.class,()->service.prove(7,node,Set.of(1L),Set.of(1L,2L),false));
        verifyNoInteractions(changes,conditions);
    }
    @Test void sourceContainmentDenialCannotBeConvertedToNavigationGrant() {
        doThrow(new AccessDeniedException("outside source")).when(conditions).verifyExistingNavigationGrants(7,List.of(1L));
        assertThrows(AccessDeniedException.class,()->service.prove(7,node("UI_ACTION",new Requirement(1,1,false)),Set.of(1L),Set.of(1L),false));
        verifyNoInteractions(changes);
    }
    @Test void directoryDoesNotDelegateUnrelatedLegacyBusinessRequirement() {
        service.prove(7,node("DIRECTORY",new Requirement(1,999,false)),Set.of(),Set.of(),false);
        verifyNoInteractions(changes,conditions);
    }
    @Test void carrierWithoutBusinessRequirementsFailsClosed() {
        assertThrows(AccessDeniedException.class,()->service.prove(7,node("UI_ACTION"),Set.of(),Set.of(),false));
    }
    @Test void revokeUsesRevokePepAndDoesNotMutateBusinessPermissions() {
        service.prove(7,node("UI_ACTION",new Requirement(1,1,false)),Set.of(1L),Set.of(1L),true);
        verify(changes).authorizeNavigation(7,List.of(),List.of(1L));
        verifyNoInteractions(conditions);
        verifyNoMoreInteractions(changes);
    }
    @Test void invalidApiClosureBlocksNewSelectionButDoesNotTrapRevocation() {
        var broken=new Node("UI_ACTION:4","MENU:2","新增","UI_ACTION","/page","create",true,List.of(new Requirement(0,1,false)),false,"Missing API mapping","revision");
        assertThrows(AccessDeniedException.class,()->service.prove(7,broken,Set.of(1L),Set.of(1L),false));
        verifyNoInteractions(changes,conditions);
        service.prove(7,broken,Set.of(),Set.of(),true);
        verifyNoInteractions(changes,conditions);
    }
    @Test void alreadyRevokedBusinessSourceDoesNotTrapStaleNavigationSelection() {
        service.prove(7,node("UI_ACTION",new Requirement(1,1,false)),Set.of(),Set.of(),true);
        verifyNoInteractions(changes,conditions);
    }
    @Test void fixedTemplateDoesNotReplaceAnExistingIndependentlyVerifiedSource() {
        var fixed=node("MENU",new Requirement(1,1,false,"{\"kind\":\"constant\",\"value\":false}"));
        service.prove(7,fixed,Set.of(1L),Set.of(1L),false);
        verify(conditions).verifyExistingNavigationGrants(7,List.of(1L));
        verify(conditions,never()).writeBatchInTransaction(anyLong(),any());
        verify(changes).authorizeNavigation(7,List.of(1L),List.of());
    }
    @Test void ownerProjectionNeverReplacesCompleteIndependentAndNegativeRequirements() {
        var linked=new Node("UI_ACTION:4","MENU:2","编辑","UI_ACTION","/page","edit",true,
            List.of(new Requirement(0,1,false),new Requirement(0,2,false),new Requirement(0,3,true)),false,"","revision",List.of(1L),List.of(2L));
        assertThrows(AccessDeniedException.class,()->service.prove(7,linked,Set.of(1L),Set.of(1L),false));
        assertThrows(AccessDeniedException.class,()->service.prove(7,linked,Set.of(1L,2L),Set.of(1L,2L,3L),false));
        verifyNoInteractions(changes,conditions);
        service.prove(7,linked,Set.of(1L,2L),Set.of(1L,2L),false);
        verify(conditions).verifyExistingNavigationGrants(7,List.of(1L,2L));
        verify(changes).authorizeNavigation(7,List.of(1L,2L),List.of());
    }

    private static com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase.Command businessCommand(Set<Long> explicit,String revision) {
        return new com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase.Command(UUID.randomUUID(),"1","a".repeat(64),Set.of(),Set.of(),
            List.of(new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(8,"ABSENT","{\"kind\":\"constant\",\"value\":false}")),List.of(),explicit,revision);
    }
    @Test void explicitBackgroundCapabilityCanCarryItsOwnScopeWithoutInventingNavigation() {
        var command=businessCommand(Set.of(8L),"b".repeat(64));
        assertDoesNotThrow(()->RoleNavigationGrants.requireExplicitBusinessIntent(List.of(),Set.of(),command));
        verifyNoInteractions(changes,conditions); // declaration itself never grants anything
    }
    @Test void unrelatedScopeCannotPiggybackOnAnotherSelectedCapability() {
        var command=businessCommand(Set.of(9L),"b".repeat(64));
        assertThrows(IllegalArgumentException.class,()->RoleNavigationGrants.requireExplicitBusinessIntent(
            List.of(node("UI_ACTION",new Requirement(0,8,false))),Set.of(),command));
    }
    @Test void existingSelectedFunctionMayChangeScopeInTheUnifiedCommand() {
        var command=businessCommand(Set.of(),"b".repeat(64));
        assertDoesNotThrow(()->RoleNavigationGrants.requireExplicitBusinessIntent(
            List.of(node("UI_ACTION",new Requirement(0,8,false))),Set.of("UI_ACTION:4"),command));
    }
    @Test void pageActionCannotFirstBeGrantedAsAStandaloneSelection() {
        var command=businessCommand(Set.of(8L),"b".repeat(64));
        var nodes=List.of(node("UI_ACTION",new Requirement(0,8,false)));
        assertThrows(IllegalArgumentException.class,()->RoleNavigationGrants.requireExplicitBusinessIntent(
            nodes,Set.of(),command));
        assertDoesNotThrow(()->RoleNavigationGrants.requireExplicitBusinessIntent(
            nodes,Set.of("UI_ACTION:4"),command));
    }
    @Test void requiresCurrentReviewedActionForNewStandaloneGrant() {
        var command=businessCommand(Set.of(8L),"b".repeat(64));
        assertThrows(IllegalArgumentException.class,()->RoleNavigationGrants.requireStandaloneSelections(command,List.of(9L)));
        assertDoesNotThrow(()->RoleNavigationGrants.requireStandaloneSelections(command,List.of(8L)));
    }
    @Test void staleBusinessDraftFailsBeforeAnyGrantCommand() {
        var command=businessCommand(Set.of(8L),"b".repeat(64));
        assertThrows(ConcurrentModificationException.class,()->RoleNavigationGrants.requireBusinessRevision(command,"c".repeat(64),false));
        verifyNoInteractions(changes,conditions);
    }
    @Test void sourceChangesRequireAnExplicitBusinessSnapshot() {
        assertThrows(IllegalArgumentException.class,()->businessCommand(Set.of(8L),null));
    }
}
