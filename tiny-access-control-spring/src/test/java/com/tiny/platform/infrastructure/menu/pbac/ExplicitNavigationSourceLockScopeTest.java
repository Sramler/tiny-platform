package com.tiny.platform.infrastructure.menu.pbac;

import java.time.*;
import java.util.*;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExplicitNavigationSourceLockScopeTest {
    @Test void selectionsLockOnlyActorRoleClosureAndKeepExplicitAncestors() {
        var db = new Rows();
        assertEquals(Set.of("MENU:101","UI_ACTION:102"), read(db));
        assertEquals(List.of(List.of(7L,9L)), db.lockedRoles);
        assertEquals(List.of(List.of(7L),List.of(9L)), db.discovery);
        assertEquals(List.of(List.of(7L,9L)), db.lockedEdges);
    }

    @Test void assignmentAddedOutsideDiscoveredClosureRejects() {
        var db = new Rows();
        db.assignmentDrift = true;
        assertThrows(AccessDeniedException.class, () -> read(db));
    }

    @Test void inheritedEdgeAddedOutsideDiscoveredClosureRejects() {
        var db = new Rows();
        db.edgeDrift = true;
        assertThrows(AccessDeniedException.class, () -> read(db));
    }

    @Test void lockedHierarchyCountsNewEdgesWithinTheDiscoveredClosureAcrossBatches() {
        assertEquals(Set.of("MENU:101"), read(new EdgeBudgetRows(false)));
        var changed = new EdgeBudgetRows(true);
        assertThrows(AccessDeniedException.class, () -> read(changed));
        assertTrue(changed.lockedSelections.isEmpty());
    }

    @Test void duplicateSelectionsAcrossRolesKeepTheOriginalPerRoleLimit() {
        var db = new Rows();
        db.overlappingSelections = true;
        assertEquals(3000, read(db).size());
        assertEquals(List.of(List.of(7L,9L), List.of(7L), List.of(9L)), db.lockedSelections);
    }

    @Test void singleRoleOverItsSelectionBudgetRejects() {
        var db = new Rows();
        db.oneRoleOverBudget = true;
        assertThrows(AccessDeniedException.class, () -> read(db));
    }

    private Set<String> read(Rows db) {
        var service = new ExplicitNavigationSelections(mock(DataSource.class), ZoneOffset.UTC);
        ReflectionTestUtils.setField(service, "jdbc", db);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { return service.read(1481, null, Instant.parse("2026-10-31T00:00:00Z")); }
        finally { TransactionSynchronizationManager.clear(); }
    }

    private static class EdgeBudgetRows extends Rows {
        private final boolean addedEdge;

        EdgeBudgetRows(boolean addedEdge) { this.addedEdge = addedEdge; }

        @Override public List<Map<String,Object>> queryForList(String sql, Map<String,?> arguments) {
            if (sql.contains("FROM role_assignment"))
                return LongStream.range(100, 200).mapToObj(role -> Map.<String,Object>of("role_id", role,
                    "status", "ACTIVE", "start_time", LocalDateTime.of(2026, 10, 30, 0, 0))).toList();
            if (!sql.contains("FROM role_hierarchy")) return super.queryForList(sql, arguments);
            @SuppressWarnings("unchecked") var ids = (List<Long>) arguments.get("ids");
            var edges = new ArrayList<Map<String,Object>>();
            for (long child : ids) {
                if (child >= 200) continue;
                if (child == 100 && addedEdge && sql.endsWith("FOR SHARE"))
                    edges.add(Map.of("child_role_id", child, "parent_role_id", 101L));
                for (long parent = 200; parent < 300; parent++)
                    edges.add(Map.of("child_role_id", child, "parent_role_id", parent));
            }
            return edges;
        }
    }

    private static class Rows extends NamedParameterJdbcTemplate {
        boolean assignmentDrift, edgeDrift, overlappingSelections, oneRoleOverBudget;
        final List<List<Long>> discovery = new ArrayList<>(), lockedRoles = new ArrayList<>(),
            lockedEdges = new ArrayList<>(), lockedSelections = new ArrayList<>();
        Rows() { super(mock(DataSource.class)); }

        @Override public List<Map<String,Object>> queryForList(String sql, Map<String,?> arguments) {
            if (sql.contains("FROM role_assignment")) {
                assertNull(arguments.get("tenant"));
                assertEquals("PLATFORM", arguments.get("scope"));
                assertEquals(1481L, arguments.get("actor"));
                assertTrue(sql.contains("principal_id=:actor"));
                return List.of(Map.of("role_id",assignmentDrift && sql.endsWith("FOR SHARE") ? 11L : 7L,
                    "status","ACTIVE","start_time",LocalDateTime.parse("2026-10-30T00:00:00")));
            }
            @SuppressWarnings("unchecked") var ids = (List<Long>) arguments.get("ids");
            assertEquals(ids.stream().sorted().toList(), ids);
            if (sql.contains("FROM role_hierarchy")) {
                assertTrue(sql.contains("child_role_id IN (:ids)"));
                boolean locked = sql.endsWith("FOR SHARE");
                (locked ? lockedEdges : discovery).add(ids);
                return ids.contains(7L) ? List.of(Map.of("child_role_id",7L,"parent_role_id",locked && edgeDrift ? 10L : 9L)) : List.of();
            }
            if (sql.contains("FROM role FORCE INDEX")) {
                assertTrue(sql.contains("id IN (:ids)"));
                lockedRoles.add(ids);
                return ids.stream().map(role -> Map.<String,Object>of("id",role,"enabled",true,"role_level","PLATFORM")).toList();
            }
            assertTrue(sql.contains("FROM role_navigation_grant FORCE INDEX (PRIMARY)"));
            assertTrue(sql.contains("WHERE role_id IN (:ids)"));
            lockedSelections.add(ids);
            if (oneRoleOverBudget || overlappingSelections) {
                if (oneRoleOverBudget || ids.size() > 1)
                    return Collections.nCopies(5001, Map.of("carrier_type","MENU","carrier_id",101L));
                return java.util.stream.LongStream.rangeClosed(1, 3000)
                    .mapToObj(id -> Map.<String,Object>of("carrier_type","MENU","carrier_id",id)).toList();
            }
            return ids.stream().map(role -> Map.<String,Object>of("carrier_type",role == 7 ? "UI_ACTION" : "MENU",
                "carrier_id",role == 7 ? 102L : 101L)).toList();
        }
    }
}
