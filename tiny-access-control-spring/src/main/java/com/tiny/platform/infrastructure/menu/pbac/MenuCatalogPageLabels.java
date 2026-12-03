package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Resolves optional control-plane page labels using the menu list policy in the carrier read transaction. */
public final class MenuCatalogPageLabels {
    private final MenuQueries queries;

    public MenuCatalogPageLabels(DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, Clock clock, ZoneId zone, Duration age, ObjectMapper mapper,
            Consumer<PbacExecutionService.AuditRecord> audit) {
        var authorization = new MenuTransaction(source,manager,releases,registry,clock,zone,age,audit);
        queries = new MenuQueries(source,authorization,mapper);
    }

    public Map<Long,String> read(Set<Long> pageIds) {
        try {
            return queries.referencePageTitles(pageIds);
        } catch (AccessDeniedException | OperationVerification.Required hidden) {
            return Map.of();
        }
    }
}
