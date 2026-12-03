package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuReferenceNavigationTest {
    private static final Instant NOW = Instant.parse("2026-11-26T01:00:00Z");
    private static final String READ = "system:role:list";
    private static final Scope SCOPE = new Scope(ScopeKind.PLATFORM, "platform");
    private static final MenuView HOST_ROOT = page(10,null,0,"PAGE","/workspace","");
    private static final MenuView HOST = page(11,10L,1,"PAGE","/workspace/manage","/views/workspace.vue");
    private static final MenuView TAB = page(12,11L,1,"TAB","/workspace/manage/roles","");
    private static final MenuView SOURCE_ROOT = page(20,null,0,"PAGE","/system","");
    private static final MenuView SOURCE = page(21,20L,1,"PAGE","/system/role","/views/role/role.vue");

    private final MenuTransaction authorization = mock(MenuTransaction.class);
    private final MenuQueries queries = mock(MenuQueries.class);
    private final ExplicitNavigationSelections selection = mock(ExplicitNavigationSelections.class);
    private final PolicyBundle bundle = mock(PolicyBundle.class);
    private final MenuTransaction.Context context = new MenuTransaction.Context(1,null,"navigation","read",
        new PolicyRelease(3,List.of(),List.of()),bundle,SCOPE,List.of(),Map.of(),NOW.plusSeconds(30),null);
    private final PbacMenuNavigation navigation = mock(PbacMenuNavigation.class,CALLS_REAL_METHODS);

    @BeforeEach void currentNavigationTransaction() {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        ReflectionTestUtils.setField(navigation,"authorization",authorization);
        ReflectionTestUtils.setField(navigation,"queries",queries);
        ReflectionTestUtils.setField(navigation,"jdbc",jdbc);
        ReflectionTestUtils.setField(navigation,"selections",selection);
        ReflectionTestUtils.setField(navigation,"clock",Clock.fixed(NOW,ZoneOffset.UTC));
        when(authorization.execute(eq("navigation"),eq("read"),any())).thenAnswer(call ->
            call.<Function<MenuTransaction.Context,?>>getArgument(2).apply(context));
        when(authorization.readNavigationInTransaction(any())).thenAnswer(call ->
            call.<Function<MenuTransaction.Context,?>>getArgument(0).apply(context));

        when(queries.navigationRows(context)).thenReturn(new MenuQueries.NavigationRows(
            List.of(HOST,TAB,SOURCE), Map.of(TAB.id(),SOURCE.id()), Set.of(SOURCE.id())));
        when(queries.heldStructuralDirectories(context)).thenReturn(List.of(HOST_ROOT,SOURCE_ROOT));
        when(queries.heldStructuralRequirementFacts(eq(context),anyList())).thenReturn(Map.of(10L,Map.of(),20L,Map.of()));
        when(selection.read(1,null,NOW)).thenReturn(Set.of("MENU:10","MENU:11","MENU:12"));
        when(authorization.structuralDenyFree(eq(context),anyMap(),eq(bundle))).thenReturn(true);

        when(jdbc.queryForList(contains("FROM menu_permission_requirement"),anyMap())).thenReturn(List.of(
            Map.of("menu_id",SOURCE.id(),"permission_id",5L,"requirement_group",0,"permission_code",READ,"enabled",true,"negated",false)));
        when(authorization.registeredAction(READ)).thenReturn(true);
        var operation = mock(OperationRegistry.Operation.class);
        when(operation.resourceType()).thenReturn("role");
        when(authorization.navigationOperation(READ)).thenReturn(operation);
        var grant = new Grant("grant","source","1",SCOPE,READ,"role",new Constant(true),NOW.minusSeconds(30),NOW.plusSeconds(30));
        when(authorization.navigationSources(context,Set.of(READ))).thenReturn(
            new MenuTransaction.NavigationSources(List.of(grant),NOW.plusSeconds(30),bundle));
        when(bundle.candidates(any())).thenReturn(List.of(policy("allow",Effect.ALLOW)));
    }

    @Test void missingRequirementRowsForHeldDeclarationRejectsBeforeEmittingTheTree() {
        when(queries.navigationRows(context)).thenReturn(new MenuQueries.NavigationRows(
            List.of(HOST,TAB,SOURCE), Map.of(TAB.id(),SOURCE.id()), Set.of(TAB.id())));
        assertThrows(AccessDeniedException.class, navigation::read);
        verify(authorization, never()).navigationSources(any(), anySet());
    }

    @Test void selectedTabUsesSourceBusinessReadWithoutAddingTheUnselectedSourceOrItsMenu() {
        var snapshot = navigation.read();
        assertEquals(List.of(HOST_ROOT.id()),snapshot.menus().stream().map(MenuView::id).toList());
        var host = snapshot.menus().getFirst().children().getFirst();
        assertEquals(HOST.id(),host.id());
        assertEquals(List.of(TAB.id()),host.children().stream().map(MenuView::id).toList());
        assertEquals(MenuView.PageLink.to(SOURCE),host.children().getFirst().contentPage());
        assertEquals(new PbacMenuNavigation.ReferencedContent(MenuView.PageLink.to(SOURCE),NOW.plusSeconds(30)),
            navigation.requireReferencedContent(TAB.id(),TAB.url(),1,null,3));
    }

    @Test void sourceWhichIsAbsentFromAuthorizedRowsCannotBeRendered() {
        when(queries.navigationRows(context)).thenReturn(new MenuQueries.NavigationRows(
            List.of(HOST,TAB), Map.of(TAB.id(),SOURCE.id()), Set.of()));
        rejected();
    }

    @Test void missingBusinessReadCannotBeReplacedByTheEntrySelection() {
        when(authorization.navigationSources(context,Set.of(READ))).thenReturn(
            new MenuTransaction.NavigationSources(List.of(),NOW.plusSeconds(30),bundle));
        rejected();
    }

    @Test void currentDenyOverridesSourceGrantAndSelectedTab() {
        when(bundle.candidates(any())).thenReturn(List.of(policy("allow",Effect.ALLOW),policy("deny",Effect.DENY)));
        rejected();
    }

    @ParameterizedTest
    @ValueSource(strings={"MENU","STRUCTURAL_ANCESTOR"})
    void deniedSourceAncestorCannotBeSkippedByEnteringThroughAnotherMenu(String kind) {
        when(authorization.structuralDenyFree(eq(context),argThat(facts ->
            "20".equals(facts.get("id")) && kind.equals(facts.get("projectionKind"))),eq(bundle))).thenReturn(false);
        rejected();
    }

    @Test void anUnselectedHostParentCannotBeSkippedBySelectingOnlyTheTab() {
        when(selection.read(1,null,NOW)).thenReturn(Set.of("MENU:10","MENU:12"));
        rejected();
    }

    private void rejected() {
        var menus = navigation.read().menus();
        assertTrue(menus.stream().flatMap(root -> root.children().stream()).allMatch(host -> host.children().isEmpty()));
        assertThrows(AccessDeniedException.class,() -> navigation.requireReferencedContent(TAB.id(),TAB.url(),1,null,3));
    }
    private static Policy policy(String id,Effect effect) {
        return new Policy(id,SCOPE,READ,"role",effect,new Constant(true),Set.of());
    }
    private static MenuView page(long id,Long parent,int type,String presentation,String path,String component) {
        return new MenuView(id,null,"PLATFORM","entry-"+id,"Entry "+id,path,"",false,0,component,"",false,
            false,type,parent,true,null,true,List.of(),MenuView.ProjectionKind.MENU,presentation);
    }
}
