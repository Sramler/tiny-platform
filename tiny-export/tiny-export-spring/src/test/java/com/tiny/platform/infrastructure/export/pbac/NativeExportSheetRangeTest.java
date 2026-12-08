package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.GrantConditionContainment;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NativeExportSheetRangeTest {
    private static final Attribute PRODUCT = new Attribute(Namespace.RESOURCE, "productCode");
    private static final Attribute TENANT = new Attribute(Namespace.RESOURCE, "tenantId");
    private static final Condition PLATFORM_ROWS = new Equal(TENANT, new Text("platform"));

    @Test
    void sameDatasetCanCaptureTwoIndependentProductRangesFromOneSource() {
        var sourceReads = new AtomicInteger();
        var sheets = List.of(sheet("First", Map.of("productCode", "  A%  ")),
                sheet("Second", Map.of("productCode", "B")));
        var ranges = NativeExportCapture.selectedRanges(sheets, dataset -> {
            sourceReads.incrementAndGet();
            return PLATFORM_ROWS;
        });

        assertEquals(1, sourceReads.get());
        assertEquals(Match.TRUE, ranges.get(0).evaluate(row("A%", "platform")));
        assertEquals(Match.FALSE, ranges.get(0).evaluate(row("A12", "platform")));
        assertEquals(Match.FALSE, ranges.get(0).evaluate(row("a%", "platform")));
        assertEquals(Match.FALSE, ranges.get(0).evaluate(row("B", "platform")));
        assertEquals(Match.FALSE, ranges.get(1).evaluate(row("A%", "platform")));
        assertEquals(Match.TRUE, ranges.get(1).evaluate(row("B", "platform")));

        var onlyFirstProduct = new All(List.of(PLATFORM_ROWS, new Equal(PRODUCT, new Text("A%"))));
        assertTrue(GrantConditionContainment.covered(ranges.get(0), List.of(onlyFirstProduct), Map.of()));
        assertFalse(GrantConditionContainment.covered(ranges.get(1), List.of(onlyFirstProduct), Map.of()));
    }

    @Test
    void missingOrBlankProductPreservesTheOriginalRange() {
        var ranges = NativeExportCapture.selectedRanges(List.of(sheet("Absent", Map.of()),
                sheet("Blank", Map.of("productCode", "   "))), dataset -> PLATFORM_ROWS);

        assertEquals(List.of(PLATFORM_ROWS, PLATFORM_ROWS), ranges);
        assertFalse(GrantConditionContainment.covered(ranges.get(0),
                List.of(new Equal(PRODUCT, new Text("A"))), Map.of()));
    }

    @Test
    void filterCannotReplaceAnExistingProductOrTenantRestriction() {
        var original = new All(List.of(PLATFORM_ROWS, new Equal(PRODUCT, new Text("A"))));
        var ranges = NativeExportCapture.selectedRanges(List.of(sheet("Allowed", Map.of("productCode", "A")),
                sheet("Other", Map.of("productCode", "B"))), dataset -> original);

        assertEquals(Match.TRUE, ranges.get(0).evaluate(row("A", "platform")));
        assertEquals(Match.FALSE, ranges.get(0).evaluate(row("A", "3")));
        assertEquals(Match.FALSE, ranges.get(1).evaluate(row("B", "platform")));
        assertEquals(Match.FALSE, ranges.get(1).evaluate(row("A", "platform")));
    }

    @Test
    void platformTestDataUsesFixedColumnsWhileOtherExportsKeepFieldAuthorization() {
        var catalog = new NativeExportDatasetCatalog();
        var platformTestData = catalog.require("demo_export_usage", true);
        assertDoesNotThrow(() -> platformTestData.validate(sheet("Test data", Map.of())));
        var secret = new NativeExportRequest.Sheet("Test data", "demo_export_usage", Map.of(),
                List.of(new NativeExportRequest.Column("API key", "apiKey", List.of(), Map.of())), null, Map.of());
        assertThrows(IllegalArgumentException.class, () -> platformTestData.validate(secret));
        assertFalse(NativeExportDatasetCatalog.requiresFieldAuthorization(true, "demo_export_usage"));
        assertTrue(NativeExportDatasetCatalog.requiresFieldAuthorization(false, "demo_export_usage"));
        assertTrue(NativeExportDatasetCatalog.requiresFieldAuthorization(true, "user"));
    }

    private static NativeExportRequest.Sheet sheet(String name, Map<String, Object> filters) {
        return new NativeExportRequest.Sheet(name, "demo_export_usage", filters,
                List.of(new NativeExportRequest.Column("ID", "id", List.of(), Map.of())), null, Map.of());
    }

    private static Map<Attribute, Value> row(String product, String tenantId) {
        return Map.of(PRODUCT, new Text(product), TENANT, new Text(tenantId));
    }
}
