package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows;
import com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows.Requirement;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Every read owns a fresh navigation decision. No business operation is authorized by this projection. */
public final class PbacMenuNavigation {
    public record Snapshot(long actorId, Long tenantId, long policyEpoch, Instant validUntil, List<MenuView> menus) {
        public Snapshot { menus = List.copyOf(menus); }
    }
    private final MenuTransaction authorization;
    private final MenuQueries queries;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final ExplicitNavigationSelections selections;

    public PbacMenuNavigation(DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, Clock clock, ZoneId zone, Duration recentAge, ObjectMapper mapper,
            Consumer<PbacExecutionService.AuditRecord> audit) {
        this(source, manager, releases, registry, clock, zone, recentAge, mapper, audit, records -> records.forEach(audit));
    }

    PbacMenuNavigation(DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, Clock clock, ZoneId zone, Duration recentAge, ObjectMapper mapper,
            Consumer<PbacExecutionService.AuditRecord> audit, Consumer<List<PbacExecutionService.AuditRecord>> batchAudit) {
        this.authorization = new MenuTransaction(source, manager, releases, registry, clock, zone, recentAge, audit, batchAudit);
        this.queries = new MenuQueries(source, authorization, mapper);
        this.jdbc = new NamedParameterJdbcTemplate(source);
        this.clock = Objects.requireNonNull(clock);
        this.selections = new ExplicitNavigationSelections(source, zone);
    }

    public Snapshot read() {
        return authorization.execute("navigation", "read", this::snapshot);
    }

    public record ReferencedContent(MenuView.PageLink page, Instant validUntil) {}

    /** Only the server calls this for a stored reference under the UI-action read transaction. */
    public ReferencedContent requireReferencedContent(long entryId, String path, long actor, Long tenant, long epoch) {
        return authorization.readNavigationInTransaction(context -> {
            if (context.actor() != actor || !Objects.equals(context.tenant(), tenant) || context.release().epoch() != epoch)
                throw new AccessDeniedException("Page reference scope changed");
            var snapshot = snapshot(context);
            var pending = new ArrayDeque<>(snapshot.menus());
            while (!pending.isEmpty()) {
                var page = pending.removeFirst();
                if (page.id() == entryId && path.equals(page.url()) && page.contentPage() != null)
                    return new ReferencedContent(page.contentPage(), snapshot.validUntil());
                pending.addAll(page.children());
            }
            throw new AccessDeniedException("Page reference is unavailable");
        });
    }

    private Snapshot snapshot(MenuTransaction.Context context) {
        var held = queries.navigationRows(context);
        var rows = held.pages();
        var directories = queries.heldStructuralDirectories(context);
        var structuralFacts = queries.heldStructuralRequirementFacts(context, directories);
        var selected=selections.read(context.actor(),context.tenant(),clock.instant());
        var parents=new HashMap<Long,Long>();
        for(var row:rows)parents.put(row.id(),row.parentId());
        for(var row:directories)parents.put(row.id(),row.parentId());
        var requirements = requirements(context, held);
        Set<String> actions = new LinkedHashSet<>();
        requirements.values().forEach(values -> values.forEach(value -> actions.add(value.action())));
        var sources = authorization.navigationSources(context, actions);
        // Current transaction sources only. Each original condition stays attached to its grant.
        record SourceKey(PolicyModel.Scope scope, String action, String resourceType) {}
        var sourceIndex = new HashMap<SourceKey, List<PolicyModel.Grant>>();
        for (var grant : sources.grants()) sourceIndex.computeIfAbsent(
            new SourceKey(grant.scope(), grant.action(), grant.resourceType()), ignored -> new ArrayList<>()).add(grant);
        var projection = new NavigationDependencyProjection();
        var states = new HashMap<String, NavigationDependencyProjection.State>();
        for (String action : actions) {
            var operation = authorization.navigationOperation(action);
            var request = new PolicyModel.Request(Long.toString(context.actor()), context.scope(), context.scope(),
                action, operation.resourceType(), true, context.facts(), clock.instant());
            var currentSources = sourceIndex.getOrDefault(new SourceKey(context.scope(), action, operation.resourceType()), List.of());
            states.put(action, projection.assess(request, currentSources, sources.bundle().candidates(request),
                sources.bundle().platformConstraints()));
        }
        var links = held.contentLinks();
        var eligible = rows.stream().filter(row ->
            NavigationRequirementRows.satisfied(requirements.getOrDefault(row.id(), List.of()), states)).toList();
        var directoryDecisions = new HashMap<Long,Boolean>();
        Predicate<MenuView> directoryAllowed = directory -> directoryDecisions.computeIfAbsent(directory.id(), id -> {
            for (String kind : List.of("MENU", "STRUCTURAL_ANCESTOR")) {
                var directoryFacts = facts(directory, List.of());
                directoryFacts.putAll(structuralFacts.get(directory.id()));
                directoryFacts.put("projectionKind", kind);
                if (!authorization.structuralDenyFree(context, directoryFacts, context.bundle())) return false;
            }
            return true;
        });
        Map<Long,MenuView> eligibleSources = Map.of();
        if (!links.isEmpty()) {
            // A source and its parents must pass navigation policy. Its sidebar entry need not be selected.
            var originalPages = eligible.stream().filter(row -> !links.containsKey(row.id())).toList();
            eligibleSources = StructuralMenuAncestors.close(context.tenant(), originalPages, directories, directoryAllowed).rows();
        }
        var visible = new LinkedHashMap<Long, MenuView>();
        for (var row : eligible) {
            if (!ExplicitNavigationSelections.menuChainSelected(row.id(),parents,selected)) continue;
            if (!localPath(row.url())) throw new AccessDeniedException("Invalid navigation route metadata");
            var bindings = requirements.getOrDefault(row.id(), List.of());
            authorization.authorize(context, "tree", Long.toString(row.id()), facts(row, bindings), Map.of());
            var target = links.get(row.id());
            if (target != null) {
                var source = eligibleSources.get(target);
                if (!"TAB".equals(row.presentation()) || !MenuPageContentReferences.reusable(source)
                        || Objects.equals(row.parentId(), target) || !Objects.toString(row.redirect(), "").isEmpty()
                        || !Objects.toString(row.component(), "").isEmpty()) continue;
                row = row.withPageContent(MenuView.PageLink.to(source), false, null);
            }
            visible.put(row.id(), row);
        }
        var closed = StructuralMenuAncestors.close(context.tenant(), visible.values(), directories, directory ->
            ExplicitNavigationSelections.menuChainSelected(directory.id(),parents,selected) && directoryAllowed.test(directory));
        for (var structural : closed.rows().values()) if (structural.projectionKind() == MenuView.ProjectionKind.STRUCTURAL_ANCESTOR)
            authorization.structuralAudit(context, structural.id(), closed.allowedDescendantWitnesses().get(structural.id()));
        var menus = tree(closed.rows());
        queries.bounded(menus);
        authorization.requireFresh(context, sources.validUntil());
        return new Snapshot(context.actor(), context.tenant(), context.release().epoch(), sources.validUntil(), menus);
    }

    private Map<Long, List<Requirement>> requirements(MenuTransaction.Context context, MenuQueries.NavigationRows held) {
        var menus = held.pages();
        if (menus.isEmpty()) return Map.of();
        var parameters = new HashMap<String, Object>();
        parameters.put("owner", context.tenant());
        parameters.put("ids", menus.stream().map(MenuView::id).toList());
        var rows = jdbc.queryForList("""
            SELECT r.tenant_id,r.menu_id,r.permission_id,r.requirement_group,r.negated,p.permission_code,p.enabled
            FROM menu_permission_requirement r
            LEFT JOIN permission p ON p.id=r.permission_id AND p.normalized_tenant_id=COALESCE(:owner,0)
            WHERE r.menu_id IN (:ids)
            ORDER BY r.menu_id,r.requirement_group,r.sort_order,r.id LIMIT 64001 FOR SHARE
            """, parameters);
        var result = NavigationRequirementRows.parse(rows, context.tenant(), "menu_id", "enabled", authorization::registeredAction);
        // Denormalized primary/string fields never become fallback authorization requirements.
        if (!result.keySet().containsAll(held.declaredRequirements()))
            throw new AccessDeniedException("Navigation requirement metadata is missing");
        return result;
    }

    private static Map<String, Object> facts(MenuView row, List<Requirement> requirements) {
        var result = new HashMap<String, Object>();
        result.put("id", Long.toString(row.id())); result.put("projectionKind", "MENU");
        result.put("ownerTenantId", row.tenantId()); result.put("name", row.name()); result.put("title", row.title());
        result.put("url", row.url()); result.put("icon", row.icon()); result.put("component", row.component());
        result.put("redirect", row.redirect()); result.put("parentId", row.parentId()); result.put("creatorId", row.createdBy());
        result.put("type", row.type()); result.put("sortOrder", row.sort()); result.put("showIcon", row.showIcon());
        result.put("hidden", row.hidden()); result.put("keepAlive", row.keepAlive()); result.put("enabled", row.enabled());
        result.put("requirementCount", requirements.size());
        result.put("groupCount", requirements.stream().map(Requirement::group).distinct().count());
        result.put("hasNegated", requirements.stream().anyMatch(Requirement::negated));
        return result;
    }

    private static List<MenuView> tree(Map<Long, MenuView> rows) {
        var children = new HashMap<Long, List<MenuView>>();
        for (var row : rows.values()) {
            var path = new HashSet<Long>();
            MenuView current = row;
            while (current != null) {
                if (!path.add(current.id()) || path.size() > 64) throw new AccessDeniedException("Invalid navigation hierarchy");
                current = current.parentId() == null ? null : rows.get(current.parentId());
            }
            if (row.parentId() != null && rows.containsKey(row.parentId()))
                children.computeIfAbsent(row.parentId(), ignored -> new ArrayList<>()).add(row);
        }
        var roots = rows.values().stream().filter(row -> row.parentId() == null).sorted(Comparator.comparingInt(MenuView::sort).thenComparingLong(MenuView::id))
            .map(row -> children(row, children)).filter(Objects::nonNull).toList();
        var paths = new HashSet<String>();
        collectPaths(roots, paths);
        return roots.stream().map(row -> redirect(row, paths)).toList();
    }
    private static MenuView children(MenuView row, Map<Long, List<MenuView>> children) {
        var values = children.getOrDefault(row.id(), List.of()).stream().sorted(Comparator.comparingInt(MenuView::sort).thenComparingLong(MenuView::id))
            .map(child -> children(child, children)).filter(Objects::nonNull).toList();
        return row.type() == 0 && values.isEmpty() ? null : row.withChildren(values);
    }
    private static void collectPaths(List<MenuView> rows, Set<String> paths) {
        for (var row : rows) { paths.add(row.url()); collectPaths(row.children(), paths); }
    }
    private static MenuView redirect(MenuView row, Set<String> paths) {
        var children = row.children().stream().map(child -> redirect(child, paths)).toList();
        String redirect = row.redirect();
        if (redirect != null && !redirect.isEmpty() && (!paths.contains(redirect) || redirect.equals(row.url())))
            redirect = children.isEmpty() ? "" : children.getFirst().url();
        return new MenuView(row.id(), row.tenantId(), row.resourceLevel(), row.name(), row.title(), row.url(), row.icon(),
            row.showIcon(), row.sort(), row.component(), redirect, row.hidden(), row.keepAlive(), row.type(), row.parentId(),
            row.enabled(), row.createdBy(), children.isEmpty(), children, row.projectionKind(), row.presentation(), null, row.contentPage(), false, null);
    }
    private static boolean localPath(String value) {
        return value != null && value.startsWith("/") && !value.startsWith("//") && !value.contains("\\")
            && !value.contains("?") && !value.contains("#") && value.codePoints().noneMatch(Character::isISOControl);
    }
}
