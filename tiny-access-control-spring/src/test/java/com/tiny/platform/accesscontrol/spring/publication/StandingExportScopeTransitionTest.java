package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StandingExportScopeTransitionTest {
    private static final String PLATFORM_ROWS = equal("tenantId", "platform");
    private static final String LEGACY_ROWS = """
            {"kind":"all","conditions":[%s,%s]}
            """.formatted(PLATFORM_ROWS, equal("productCode", "PREVIOUS_TEST_PRODUCT"));
    private static final String FIELD = equal("field", "id");

    @Test
    void canProposePlatformTestDataRowsWhileKeepingOtherGrants() {
        assertDoesNotThrow(() -> JdbcWorkloadSourceGovernanceService.requireStandingExportTransition(
                grants(LEGACY_ROWS, FIELD), withoutField(PLATFORM_ROWS)));
    }

    @Test
    void rejectsUnrestrictedRowsAndChangedFieldGrants() {
        assertThrows(AccessDeniedException.class, () -> JdbcWorkloadSourceGovernanceService.requireStandingExportTransition(
                grants(LEGACY_ROWS, FIELD), withoutField("{\"kind\":\"constant\",\"value\":true}")));
        assertThrows(AccessDeniedException.class, () -> JdbcWorkloadSourceGovernanceService.requireStandingExportTransition(
                grants(LEGACY_ROWS, FIELD), grants(PLATFORM_ROWS, equal("field", "notes"))));
    }

    private static List<Grant> withoutField(String rows) {
        return grants(rows, FIELD).stream()
                .filter(grant -> !"platform:export:field".equals(grant.action()))
                .toList();
    }

    private static List<Grant> grants(String rows, String fields) {
        var result = new ArrayList<Grant>();
        for (var action : List.of("submit", "execute", "publish", "download")) {
            result.add(new Grant(result.size(), "PLATFORM", null, "platform:export:" + action,
                    "native-export-job", equal("ownerId", "1481")));
        }
        result.add(new Grant(result.size(), "PLATFORM", null, "platform:export:field", "native-export-field", fields));
        result.add(new Grant(result.size(), "PLATFORM", null, "platform:export:usage-row", "native-export-usage", rows));
        return result;
    }

    private static String equal(String name, String value) {
        return """
                {"kind":"equal","attribute":{"namespace":"RESOURCE","name":"%s"},"expected":{"kind":"text","value":"%s"}}
                """.formatted(name, value);
    }
}
